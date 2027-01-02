namespace Hypaxel;

/// <summary>Options for <see cref="XlsxReader"/>.</summary>
public sealed class XlsxReaderOptions
{
    /// <summary>
    /// Largest amount of text (UTF-8 bytes) the shared string table may hold. Default: 1 GiB.
    /// </summary>
    /// <remarks>
    /// The shared string table is the one part of a workbook that must be held in memory to read rows;
    /// everything else is streamed. Lower this when reading untrusted uploads.
    /// </remarks>
    public long MaxSharedStringsBytes { get; set; } = 1L << 30;

    /// <summary>Most Excel tables one worksheet may have, for <see cref="XlsxReader.GetTables(int)"/>. Default: 4,096.</summary>
    public int MaxTables { get; set; } = 4096;

    /// <summary>
    /// Largest amount of names (UTF-8 bytes) the tables of one worksheet may hold: table names, column names
    /// and custom style names, plus 32 bytes per column. Default: 64 MiB.
    /// </summary>
    public long MaxTableBytes { get; set; } = 64L * 1024 * 1024;

    /// <summary>
    /// Most merged ranges one worksheet may have, for <see cref="XlsxReader.GetMergedRanges(int)"/>. Default: 1,048,576.
    /// </summary>
    /// <remarks>The ranges are returned as a list in memory, 16 bytes each.</remarks>
    public int MaxMergedRanges { get; set; } = 1 << 20;

    /// <summary>
    /// Largest single XML token (a tag with its attributes, or a run of text) in any part. Default: 16 MiB.
    /// </summary>
    /// <remarks>
    /// The reader's buffer for a part grows up to this size. Values below 64 KiB are treated as 64 KiB:
    /// a single cell can hold over 100 KB of XML-escaped text.
    /// </remarks>
    public int MaxTokenBytes { get; set; } = 16 * 1024 * 1024;

    /// <summary>
    /// Largest amount of inline text (bytes of UTF-16, two per character) one row may hold. Default: 256 MiB.
    /// </summary>
    /// <remarks>Shared strings do not count; they are limited by <see cref="MaxSharedStringsBytes"/>.</remarks>
    public long MaxRowTextBytes { get; set; } = 256L * 1024 * 1024;

    /// <summary>
    /// Decompresses worksheets and the shared string table on a thread-pool thread, up to four 256 KiB chunks
    /// ahead of the parser, so that inflating and parsing overlap. Default: false.
    /// </summary>
    /// <remarks>
    /// Turn it on to read one large workbook sooner when the machine has idle cores: reading takes about 30%
    /// less time, but about 20% more CPU in total, and each open worksheet holds 1 MiB of buffers. Leave it
    /// off on servers that read many workbooks at once: when every core is busy, the extra CPU makes the total
    /// slower. Errors are reported on the reading thread exactly as without it, and disposing the
    /// <see cref="WorksheetReader"/> stops the background work.
    /// </remarks>
    public bool BackgroundDecompression { get; set; }

    /// <summary>
    /// Also returns the rows that the file stores without any value, for example a spacer row with a height
    /// or an empty hidden row. Default: false.
    /// </summary>
    /// <remarks>
    /// Such a row has no cells (<see cref="XlsxRow.Count"/> is 0) but carries its number and properties.
    /// Rows that the file does not store are never returned.
    /// </remarks>
    public bool IncludeEmptyRows { get; set; }

    /// <summary>When true the stream passed to the reader is disposed together with it. Default: false.</summary>
    public bool OwnsStream { get; set; }

    internal void Validate()
    {
        if (MaxSharedStringsBytes < 0)
        {
            throw new ArgumentOutOfRangeException(nameof(MaxSharedStringsBytes), MaxSharedStringsBytes, "The limit cannot be negative.");
        }

        Positive(MaxTables, nameof(MaxTables));
        Positive(MaxTableBytes, nameof(MaxTableBytes));
        Positive(MaxMergedRanges, nameof(MaxMergedRanges));
        Positive(MaxTokenBytes, nameof(MaxTokenBytes));
        Positive(MaxRowTextBytes, nameof(MaxRowTextBytes));
    }

    private static void Positive(long value, string name)
    {
        if (value < 1)
        {
            throw new ArgumentOutOfRangeException(name, value, "The limit must be at least 1.");
        }
    }
}

/// <summary>Whether a sheet is shown in Excel's tab bar.</summary>
public enum SheetVisibility
{
    /// <summary>Shown.</summary>
    Visible,

    /// <summary>Hidden; the user can unhide it.</summary>
    Hidden,

    /// <summary>Hidden; only VBA can unhide it.</summary>
    VeryHidden,
}

/// <summary>What a sheet contains.</summary>
public enum SheetKind
{
    /// <summary>A grid of cells.</summary>
    Worksheet,

    /// <summary>A sheet that only holds a chart; it has no rows.</summary>
    Chartsheet,

    /// <summary>A dialog sheet or Excel 4 macro sheet.</summary>
    Other,
}

/// <summary>A sheet listed in the workbook.</summary>
/// <param name="Name">The sheet name.</param>
/// <param name="Visibility">Whether the tab is shown.</param>
/// <param name="Kind">Worksheet, chart sheet or other.</param>
public sealed record SheetInfo(string Name, SheetVisibility Visibility, SheetKind Kind)
{
    internal string? Part { get; init; }
}
