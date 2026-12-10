namespace Hypaxel.Internal.Reading;

/// <summary>Reads the <c>&lt;mergeCells&gt;</c> of a worksheet part, skipping the cell data before it.</summary>
internal static class MergedRangeReader
{
    /// <param name="xml">The worksheet part.</param>
    /// <param name="limit">The configured <see cref="XlsxReaderOptions.MaxMergedRanges"/>.</param>
    public static MergedRange[] Read(Utf8XmlReader xml, int limit)
    {
        var ranges = new List<MergedRange>();
        var inMergeCells = false;
        while (true)
        {
            var token = xml.Next();
            if (token == XmlToken.Eof)
            {
                break;
            }

            if (token == XmlToken.End)
            {
                if (inMergeCells && xml.Depth == 1)
                {
                    xml.Drain();
                    break;
                }

                continue;
            }

            if (token is not (XmlToken.Start or XmlToken.Empty))
            {
                continue;
            }

            var level = token == XmlToken.Start ? xml.Depth - 1 : xml.Depth;
            var name = xml.Name;
            if (level == 0)
            {
                continue;
            }

            if (level == 1 && token == XmlToken.Start)
            {
                if (name.SequenceEqual("sheetData"u8))
                {
                    xml.SkipToEndTag("sheetData"u8);
                }
                else if (name.SequenceEqual("mergeCells"u8))
                {
                    inMergeCells = true;
                }
                else
                {
                    xml.SkipElement();
                }

                continue;
            }

            if (level == 2 && inMergeCells && name.SequenceEqual("mergeCell"u8))
            {
                Add(xml, ranges, limit);
            }

            if (token == XmlToken.Start)
            {
                xml.SkipElement();
            }
        }

        ranges.Sort(static (a, b) => a.FirstRow != b.FirstRow ? a.FirstRow.CompareTo(b.FirstRow) : a.FirstColumn.CompareTo(b.FirstColumn));
        return [.. ranges];
    }

    private static void Add(Utf8XmlReader xml, List<MergedRange> ranges, int limit)
    {
        if (!XmlAttributes.TryGet(xml.Attributes, "ref"u8, out var raw) || !TryParse(raw, out var range))
        {
            throw xml.Malformed("A merged range has no valid cell range.");
        }

        if (range.FirstRow == range.LastRow && range.FirstColumn == range.LastColumn)
        {
            return;
        }

        if (ranges.Count >= limit)
        {
            throw XlsxReadException.LimitExceeded(xml.Part, $"The sheet has more than {limit} merged ranges (XlsxReaderOptions.MaxMergedRanges).");
        }

        ranges.Add(range);
    }

    /// <summary>Parses <c>A1:C3</c> or a single cell; a reversed range such as <c>C3:A1</c> is normalised.</summary>
    internal static bool TryParse(ReadOnlySpan<byte> raw, out MergedRange range)
    {
        range = default;
        raw = raw.Trim(" \t\r\n\f"u8);
        var colon = raw.IndexOf((byte)':');
        var first = colon < 0 ? raw : raw[..colon];
        var last = colon < 0 ? raw : raw[(colon + 1)..];
        if (!TableReader.TryParseCell(first, out var r1, out var c1) || !TableReader.TryParseCell(last, out var r2, out var c2))
        {
            return false;
        }

        range = new MergedRange(Math.Min(r1, r2), Math.Min(c1, c2), Math.Max(r1, r2), Math.Max(c1, c2));
        return true;
    }
}
