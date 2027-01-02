using System.Diagnostics;
using System.Globalization;
using Hypaxel;

/// <summary>
/// Reads the merged ranges of a large sheet: the 10-column dataset of <see cref="WriteBenchmarks"/> with every
/// tenth row's first two cells merged, so the ranges sit after the whole of the cell data.
/// </summary>
public static class MergedRangeCases
{
    public static readonly (string Name, Func<string, long> Run)[] All =
    [
        ("Hypaxel GetMergedRanges", HypaxelMergedRanges),
        ("Hypaxel GetMergedRanges (background inflate)", path => HypaxelMergedRanges(path, new XlsxReaderOptions { BackgroundDecompression = true })),
        ("Hypaxel, all rows", path => ReadCases.HypaxelTyped(path).Cells),
        ("ExcelDataReader MergeCells", ExcelDataReaderMergeCells),
        ("Inflate only (System.IO.Compression)", InflateOnly),
    ];

    public static string Generate(int rows)
    {
        var path = Path.Combine(Path.GetTempPath(), $"hypaxel-merged-{rows}.xlsx");
        if (File.Exists(path))
        {
            return path;
        }

        var temp = path + ".tmp";
        using (var writer = new XlsxWriter(File.Create(temp), new XlsxWriterOptions { OwnsStream = true }))
        {
            var sheet = writer.AddWorksheet("Data");
            foreach (var r in Data.Create(rows))
            {
                sheet.AddRow(r.Id, r.Name, r.Category, r.Price, r.Amount, r.Created, r.Active, r.Quantity, r.Comment, r.Ratio);
            }

            // A1:B1, A11:B11, ... (0-based row and column indexes).
            for (var row = 0; row < rows; row += 10)
            {
                sheet.MergeCells(row, 0, row, 1);
            }

            writer.Complete();
        }

        File.Move(temp, path, overwrite: true);
        return path;
    }

    public static long HypaxelMergedRanges(string path) => HypaxelMergedRanges(path, null);

    public static long HypaxelMergedRanges(string path, XlsxReaderOptions? options)
    {
        using var reader = XlsxReader.Open(path, options);
        return reader.GetMergedRanges(0).Count;
    }

    public static long ExcelDataReaderMergeCells(string path)
    {
        System.Text.Encoding.RegisterProvider(System.Text.CodePagesEncodingProvider.Instance);
        using var stream = File.OpenRead(path);
        using var reader = global::ExcelDataReader.ExcelReaderFactory.CreateOpenXmlReader(stream);
        return reader.MergeCells.Length;
    }

    /// <summary>The floor for any merged-range pass: decompresses the worksheet part and returns its size in bytes.</summary>
    public static long InflateOnly(string path)
    {
        using var zip = System.IO.Compression.ZipFile.OpenRead(path);
        using var part = zip.GetEntry("xl/worksheets/sheet1.xml")!.Open();
        var buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = part.Read(buffer)) > 0)
        {
            total += read;
        }

        return total;
    }

    /// <summary>
    /// Best of three after one warm-up, with the CPU time of that run and the managed allocations of one run.
    /// Pass a case name to run only that case, so that its peak memory can be measured in a fresh process
    /// (<c>/usr/bin/time -l</c> on macOS).
    /// </summary>
    public static void RunQuick(int rows, string? only)
    {
        var path = Generate(rows);
        foreach (var (name, run) in All)
        {
            if (only is not null && !name.Equals(only, StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            var result = run(path);
            var best = double.MaxValue;
            var bestCpu = 0.0;
            long allocated = 0;
            var process = Process.GetCurrentProcess();
            for (var i = 0; i < 3; i++)
            {
                GC.Collect();
                GC.WaitForPendingFinalizers();
                var before = GC.GetTotalAllocatedBytes(true);
                process.Refresh();
                var cpuBefore = process.TotalProcessorTime;
                var watch = Stopwatch.StartNew();
                result = run(path);
                var elapsed = watch.Elapsed.TotalMilliseconds;
                process.Refresh();
                if (elapsed < best)
                {
                    best = elapsed;
                    bestCpu = (process.TotalProcessorTime - cpuBefore).TotalMilliseconds;
                }

                allocated = GC.GetTotalAllocatedBytes(true) - before;
            }

            Console.WriteLine(string.Create(
                CultureInfo.InvariantCulture,
                $"{name,-46} {best,8:N0} ms  {bestCpu,8:N0} ms CPU  {allocated / 1048576.0,9:N1} MB allocated  {new FileInfo(path).Length / 1048576.0,5:N1} MB file  result={result}"));
        }
    }
}
