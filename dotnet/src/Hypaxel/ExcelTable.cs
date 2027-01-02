using System.Globalization;
using System.Text;
using Hypaxel.Internal;

namespace Hypaxel;

/// <summary>
/// A table style: one of Excel's built-in styles from the table style gallery, or a custom style
/// that the workbook defines, referenced by name.
/// </summary>
public readonly record struct TableStyle
{
    private enum Family : byte
    {
        None,
        Light,
        Medium,
        Dark,
        Custom,
    }

    private readonly Family _family;
    private readonly byte _number;
    private readonly string? _custom;

    private TableStyle(Family family, int number, string? custom = null)
    {
        _family = family;
        _number = (byte)number;
        _custom = custom;
    }

    /// <summary>No table formatting (filter buttons and structured references still work).</summary>
    public static TableStyle None => default;

    /// <summary><c>TableStyleMedium2</c>, Excel's default for new tables.</summary>
    public static TableStyle Default => Medium(2);

    /// <summary><c>TableStyleLight1</c> to <c>TableStyleLight21</c>.</summary>
    public static TableStyle Light(int number) => Create(Family.Light, number, 21);

    /// <summary><c>TableStyleMedium1</c> to <c>TableStyleMedium28</c>.</summary>
    public static TableStyle Medium(int number) => Create(Family.Medium, number, 28);

    /// <summary><c>TableStyleDark1</c> to <c>TableStyleDark11</c>.</summary>
    public static TableStyle Dark(int number) => Create(Family.Dark, number, 11);

    /// <summary>
    /// A custom table style, written verbatim as the style name. The workbook must define the style
    /// (for example a template that already contains it); otherwise Excel shows the table unformatted.
    /// </summary>
    /// <remarks>A name equal to a built-in one (such as <c>TableStyleMedium9</c>) is kept as a custom style and written as given.</remarks>
    /// <param name="name">1 to 255 UTF-16 code units on a single line, without characters that XML 1.0 does not allow.</param>
    /// <exception cref="ArgumentNullException"><paramref name="name"/> is null.</exception>
    /// <exception cref="ArgumentException"><paramref name="name"/> is not a valid table style name.</exception>
    public static TableStyle Custom(string name)
    {
        ArgumentNullException.ThrowIfNull(name);
        if (!IsValidCustomName(name))
        {
            throw new ArgumentException(InvalidCustomName, nameof(name));
        }

        return new TableStyle(Family.Custom, 0, name);
    }

    /// <summary>
    /// The style a file names: a built-in name (ignoring surrounding white space) gives that built-in style,
    /// an empty name gives <see cref="None"/>, and any other name gives a custom style with the name unchanged.
    /// </summary>
    /// <remarks>The name is not validated; <see cref="Worksheet.AddTable"/> rejects an invalid custom name.</remarks>
    /// <exception cref="ArgumentNullException"><paramref name="name"/> is null.</exception>
    public static TableStyle FromName(string name)
    {
        ArgumentNullException.ThrowIfNull(name);
        return name.Length == 0 ? None
            : TryParseBuiltIn(name.AsSpan().Trim(" \t\r\n\f"), out var builtIn) ? builtIn
            : new TableStyle(Family.Custom, 0, name);
    }

    /// <summary>True for a custom style.</summary>
    public bool IsCustom => _family == Family.Custom;

    /// <summary>
    /// The style name used in the file (e.g. <c>TableStyleMedium2</c> or a custom style's name), or null for <see cref="None"/>.
    /// </summary>
    public string? Name => _family switch
    {
        Family.None => null,
        Family.Custom => _custom,
        _ => $"TableStyle{_family}{_number}",
    };

    /// <inheritdoc />
    public override string ToString() => Name ?? "None";

    internal const string InvalidCustomName = "Invalid table style name: custom style names must be 1 to 255 characters on one line, without control characters.";

    internal static bool IsValidCustomName(string name)
    {
        var count = 0;
        for (var i = 0; i < name.Length; i++)
        {
            var c = name[i];
            if (char.IsHighSurrogate(c) && i + 1 < name.Length && char.IsLowSurrogate(name[i + 1]))
            {
                i++;
            }
            else if (c < ' ' || char.IsSurrogate(c) || c is '\uFFFE' or '\uFFFF')
            {
                return false;
            }

            count++;
        }

        return count >= 1 && name.Length <= 255;
    }

    private static bool TryParseBuiltIn(ReadOnlySpan<char> name, out TableStyle style)
    {
        style = None;
        if (!name.StartsWith("TableStyle", StringComparison.Ordinal))
        {
            return false;
        }

        name = name[10..];
        var digits = name.IndexOfAnyInRange('0', '9');
        if (digits < 0 || !byte.TryParse(name[digits..], NumberStyles.None, CultureInfo.InvariantCulture, out var number))
        {
            return false;
        }

        var family = name[..digits];
        Family? match = family.SequenceEqual("Light") && number is >= 1 and <= 21 ? Family.Light
            : family.SequenceEqual("Medium") && number is >= 1 and <= 28 ? Family.Medium
            : family.SequenceEqual("Dark") && number is >= 1 and <= 11 ? Family.Dark
            : null;
        if (match is not { } found)
        {
            return false;
        }

        style = new TableStyle(found, number);
        return true;
    }

    private static TableStyle Create(Family family, int number, int max)
    {
        if (number < 1 || number > max)
        {
            throw new ArgumentOutOfRangeException(nameof(number), number, $"{family} table styles are numbered 1 to {max}.");
        }

        return new TableStyle(family, number);
    }
}

/// <summary>
/// An Excel table (a <c>ListObject</c>): a named, styled range with a header row and filter buttons,
/// added with <see cref="Worksheet.AddTable"/>.
/// </summary>
/// <remarks>
/// With a header row (the default), <see cref="Columns"/> must list the header texts exactly as written
/// in the range's first row: Excel identifies table columns by those names and repairs the file otherwise.
/// </remarks>
/// <example>
/// <code>
/// await sheet.AddRowAsync("Product", "Units");
/// await sheet.AddRowAsync("Widget", 3);
/// await sheet.AddRowAsync("Gadget", 5);
/// sheet.AddTable(new ExcelTable(0, 0, sheet.RowCount - 1, 1) { Name = "Orders", Columns = ["Product", "Units"] });   // A1:B3
/// </code>
/// </example>
public sealed record ExcelTable
{
    /// <summary>Creates a table over a range (0-based, inclusive: 0, 0 is cell A1) whose first row is the header.</summary>
    public ExcelTable(int firstRow, int firstColumn, int lastRow, int lastColumn)
    {
        FirstRow = firstRow;
        FirstColumn = firstColumn;
        LastRow = lastRow;
        LastColumn = lastColumn;
    }

    /// <summary>0-based index of the top row (the header row, if the table has one).</summary>
    public int FirstRow { get; init; }

    /// <summary>0-based index of the left column (A = 0).</summary>
    public int FirstColumn { get; init; }

    /// <summary>0-based index of the bottom row.</summary>
    public int LastRow { get; init; }

    /// <summary>0-based index of the right column.</summary>
    public int LastColumn { get; init; }

    /// <summary>
    /// Workbook-unique name used in structured references (e.g. <c>Orders[Units]</c>); null gives
    /// <c>Table1</c>, <c>Table2</c>, …
    /// </summary>
    public string? Name { get; init; }

    /// <summary>Column names; required with a header row, otherwise <c>Column1</c>, <c>Column2</c>, … by default.</summary>
    public IReadOnlyList<string>? Columns { get; init; }

    /// <summary>Table style. Default: <see cref="TableStyle.Default"/> (<c>TableStyleMedium2</c>).</summary>
    public TableStyle Style { get; init; } = TableStyle.Default;

    /// <summary>The first row of the range holds the column names. Default: true.</summary>
    public bool ShowHeaderRow { get; init; } = true;

    /// <summary>Filter buttons in the header row. Default: true.</summary>
    public bool ShowAutoFilter { get; init; } = true;

    /// <summary>Banded rows. Default: true.</summary>
    public bool ShowRowStripes { get; init; } = true;

    /// <summary>Banded columns. Default: false.</summary>
    public bool ShowColumnStripes { get; init; }

    /// <summary>Highlights the first column. Default: false.</summary>
    public bool HighlightFirstColumn { get; init; }

    /// <summary>Highlights the last column. Default: false.</summary>
    public bool HighlightLastColumn { get; init; }

    /// <summary>
    /// The last row of the range is the table's totals row. Reported by the reader; the writer cannot
    /// write totals rows and rejects a table that has one. Default: false.
    /// </summary>
    public bool HasTotalsRow { get; init; }

    /// <summary>
    /// Compares every property; <see cref="Columns"/> is compared name by name (ordinal), so a table read back
    /// from a file equals the table that was written. A null <see cref="Columns"/> equals only null.
    /// </summary>
    public bool Equals(ExcelTable? other) =>
        other is not null
        && FirstRow == other.FirstRow
        && FirstColumn == other.FirstColumn
        && LastRow == other.LastRow
        && LastColumn == other.LastColumn
        && string.Equals(Name, other.Name, StringComparison.Ordinal)
        && ColumnsEqual(Columns, other.Columns)
        && Style == other.Style
        && ShowHeaderRow == other.ShowHeaderRow
        && ShowAutoFilter == other.ShowAutoFilter
        && ShowRowStripes == other.ShowRowStripes
        && ShowColumnStripes == other.ShowColumnStripes
        && HighlightFirstColumn == other.HighlightFirstColumn
        && HighlightLastColumn == other.HighlightLastColumn
        && HasTotalsRow == other.HasTotalsRow;

    /// <inheritdoc/>
    public override int GetHashCode()
    {
        var hash = new HashCode();
        hash.Add(FirstRow);
        hash.Add(FirstColumn);
        hash.Add(LastRow);
        hash.Add(LastColumn);
        hash.Add(Name, StringComparer.Ordinal);
        if (Columns is { } columns)
        {
            hash.Add(columns.Count);
            foreach (var column in columns)
            {
                hash.Add(column, StringComparer.Ordinal);
            }
        }
        else
        {
            hash.Add(-1);
        }

        hash.Add(Style);
        hash.Add(ShowHeaderRow);
        hash.Add(ShowAutoFilter);
        hash.Add(ShowRowStripes);
        hash.Add(ShowColumnStripes);
        hash.Add(HighlightFirstColumn);
        hash.Add(HighlightLastColumn);
        hash.Add(HasTotalsRow);
        return hash.ToHashCode();
    }

    private static bool ColumnsEqual(IReadOnlyList<string>? a, IReadOnlyList<string>? b)
    {
        if (ReferenceEquals(a, b))
        {
            return true;
        }

        if (a is null || b is null || a.Count != b.Count)
        {
            return false;
        }

        for (var i = 0; i < a.Count; i++)
        {
            if (!string.Equals(a[i], b[i], StringComparison.Ordinal))
            {
                return false;
            }
        }

        return true;
    }
}

/// <summary>A validated table, kept until its worksheet completes.</summary>
internal sealed class TableDefinition
{
    private readonly string[] _columns;
    private readonly ExcelTable _table;

    private TableDefinition(ExcelTable table, CellRange range, int id, string name, string[] columns)
    {
        _table = table;
        _columns = columns;
        Id = id;
        Name = name;
        Range = range;
    }

    public int Id { get; }

    public string Name { get; }

    public CellRange Range { get; }

    /// <summary>Validates <paramref name="table"/>; <paramref name="isTaken"/> reports whether a name is already used in the workbook.</summary>
    public static TableDefinition Create(ExcelTable table, int id, Func<string, bool> isTaken)
    {
        ArgumentNullException.ThrowIfNull(table);
        var range = CellRange.FromIndexes(table.FirstRow, table.FirstColumn, table.LastRow, table.LastColumn);
        if (table.ShowHeaderRow && range.FirstRow == range.LastRow)
        {
            throw new ArgumentException("A table with a header row needs at least one data row.", nameof(table));
        }

        if (table.HasTotalsRow)
        {
            throw new ArgumentException("Tables with a totals row can be read but not written.", nameof(table));
        }

        if (table.Style.IsCustom && !TableStyle.IsValidCustomName(table.Style.Name!))
        {
            throw new ArgumentException(TableStyle.InvalidCustomName, nameof(table));
        }

        string name;
        if (table.Name is { } requested)
        {
            ValidateName(requested);
            name = requested;
        }
        else
        {
            name = $"Table{id}";
        }

        if (isTaken(name))
        {
            throw new ArgumentException($"A table named '{name}' already exists (table names are unique in the workbook and case-insensitive).", nameof(table));
        }

        var width = range.LastColumn - range.FirstColumn + 1;
        string[] columns;
        if (table.Columns is not { Count: > 0 })
        {
            if (table.ShowHeaderRow)
            {
                throw new ArgumentException("A table with a header row needs its column names (ExcelTable.Columns).", nameof(table));
            }

            columns = new string[width];
            for (var i = 0; i < width; i++)
            {
                columns[i] = $"Column{i + 1}";
            }
        }
        else
        {
            columns = [.. table.Columns];
        }

        if (columns.Length != width)
        {
            throw new ArgumentException($"The number of table column names ({columns.Length}) must equal the width of the range ({width}).", nameof(table));
        }

        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var column in columns)
        {
            if (string.IsNullOrEmpty(column) || column.Length > 255)
            {
                throw new ArgumentException("Table column names must be 1 to 255 characters.", nameof(table));
            }

            if (!seen.Add(column))
            {
                throw new ArgumentException($"Table column names must be unique (case-insensitive); '{column}' is repeated.", nameof(table));
            }
        }

        return new TableDefinition(table, range, id, name, columns);
    }

    public void WriteTo(Utf8XmlBuffer x)
    {
        var range = Range.ToString();
        x.WriteRaw(Xml.Declaration);
        x.WriteRaw("<table xmlns=\""u8);
        x.WriteRaw(Xml.SpreadsheetMlNamespace);
        x.WriteRaw("\" id=\""u8);
        x.Write(Id);
        x.WriteRaw("\" name=\""u8);
        x.WriteEscaped(Name);
        x.WriteRaw("\" displayName=\""u8);
        x.WriteEscaped(Name);
        x.WriteRaw("\" ref=\""u8);
        x.WriteEscaped(range);
        x.WriteByte((byte)'"');
        if (!_table.ShowHeaderRow)
        {
            x.WriteRaw(" headerRowCount=\"0\""u8);
        }

        x.WriteRaw(" totalsRowShown=\"0\">"u8);
        if (_table.ShowAutoFilter && _table.ShowHeaderRow)
        {
            x.WriteRaw("<autoFilter ref=\""u8);
            x.WriteEscaped(range);
            x.WriteRaw("\"/>"u8);
        }

        x.WriteRaw("<tableColumns count=\""u8);
        x.Write(_columns.Length);
        x.WriteRaw("\">"u8);
        for (var i = 0; i < _columns.Length; i++)
        {
            x.WriteRaw("<tableColumn id=\""u8);
            x.Write(i + 1);
            x.WriteRaw("\" name=\""u8);
            WriteColumnName(x, _columns[i]);
            x.WriteRaw("\"/>"u8);
        }

        x.WriteRaw("</tableColumns><tableStyleInfo"u8);
        if (_table.Style.Name is { } style)
        {
            x.WriteRaw(" name=\""u8);
            x.WriteEscaped(style);
            x.WriteByte((byte)'"');
        }

        x.WriteRaw(_table.HighlightFirstColumn ? " showFirstColumn=\"1\""u8 : " showFirstColumn=\"0\""u8);
        x.WriteRaw(_table.HighlightLastColumn ? " showLastColumn=\"1\""u8 : " showLastColumn=\"0\""u8);
        x.WriteRaw(_table.ShowRowStripes ? " showRowStripes=\"1\""u8 : " showRowStripes=\"0\""u8);
        x.WriteRaw(_table.ShowColumnStripes ? " showColumnStripes=\"1\""u8 : " showColumnStripes=\"0\""u8);
        x.WriteRaw("/></table>"u8);
    }

    /// <summary>
    /// Writes line breaks and tabs (which attribute normalization would turn into spaces) as
    /// <c>_xHHHH_</c> escapes, as Excel does for table column names.
    /// </summary>
    private static void WriteColumnName(Utf8XmlBuffer x, ReadOnlySpan<char> name)
    {
        while (true)
        {
            var index = name.IndexOfAny('\n', '\r', '\t');
            if (index < 0)
            {
                x.WriteEscaped(name);
                return;
            }

            x.WriteEscaped(name[..index]);
            x.WriteRaw(name[index] switch
            {
                '\n' => "_x000A_"u8,
                '\r' => "_x000D_"u8,
                _ => "_x0009_"u8,
            });
            name = name[(index + 1)..];
        }
    }

    /// <summary>
    /// Table names follow Excel's defined-name rules: they start with a letter, <c>_</c> or <c>\</c>,
    /// contain only letters, digits, <c>_</c>, <c>.</c> and <c>\</c>, are at most 255 characters and
    /// cannot look like a cell reference.
    /// </summary>
    internal static void ValidateName(string name)
    {
        var valid = name.Length is > 0 and <= 255 && !LooksLikeReference(name);
        var first = true;
        foreach (var rune in name.EnumerateRunes())
        {
            if (!valid)
            {
                break;
            }

            valid = first
                ? Rune.IsLetter(rune) || rune.Value is '_' or '\\'
                : Rune.IsLetterOrDigit(rune) || rune.Value is '_' or '.' or '\\';
            first = false;
        }

        if (!valid)
        {
            throw new ArgumentException(
                $"'{name}' is not a valid table name: names start with a letter, '_' or '\\', contain only letters, digits, '_' and '.', and cannot look like a cell reference.",
                nameof(name));
        }
    }

    /// <summary>A1-style (<c>XFD1048576</c>) and R1C1-style (<c>R</c>, <c>C</c>, <c>R2</c>, <c>RC3</c>, …) references are not valid names.</summary>
    private static bool LooksLikeReference(string name)
    {
        var upper = string.Create(name.Length, name, static (span, source) =>
        {
            for (var i = 0; i < span.Length; i++)
            {
                var c = source[i];
                span[i] = char.IsAsciiLetterLower(c) ? (char)(c - 32) : c;
            }
        });
        var letters = 0;
        while (letters < upper.Length && char.IsAsciiLetterUpper(upper[letters]))
        {
            letters++;
        }

        var digits = upper.AsSpan(letters);
        if (letters is >= 1 and <= 3 && !digits.IsEmpty && !digits.ContainsAnyExceptInRange('0', '9'))
        {
            var column = 0;
            foreach (var c in upper.AsSpan(0, letters))
            {
                column = (column * 26) + (c - 'A' + 1);
            }

            if (column <= CellReference.MaxColumns
                && long.TryParse(digits, out var row)
                && row is >= 1 and <= CellReference.MaxRows)
            {
                return true;
            }
        }

        var i = 0;
        if (i < upper.Length && upper[i] == 'R')
        {
            i++;
            while (i < upper.Length && char.IsAsciiDigit(upper[i]))
            {
                i++;
            }
        }

        if (i < upper.Length && upper[i] == 'C')
        {
            i++;
            while (i < upper.Length && char.IsAsciiDigit(upper[i]))
            {
                i++;
            }
        }

        return i > 0 && i == upper.Length;
    }
}

/// <summary>An inclusive, validated range of cells, held as 1-based row and column numbers like the file format.</summary>
internal readonly record struct CellRange(int FirstRow, int FirstColumn, int LastRow, int LastColumn)
{
    /// <summary>Validates a range of 0-based positions, as the public API takes them, and converts it to 1-based numbers.</summary>
    public static CellRange FromIndexes(int firstRow, int firstColumn, int lastRow, int lastColumn)
    {
        CellReference.ValidateRowIndex(firstRow, nameof(firstRow));
        CellReference.ValidateColumnIndex(firstColumn, nameof(firstColumn));
        CellReference.ValidateRowIndex(lastRow, nameof(lastRow));
        CellReference.ValidateColumnIndex(lastColumn, nameof(lastColumn));
        if (lastRow < firstRow || lastColumn < firstColumn)
        {
            throw new ArgumentException("The range end must not precede its start.");
        }

        return new CellRange(firstRow + 1, firstColumn + 1, lastRow + 1, lastColumn + 1);
    }

    /// <summary>True when the two ranges share at least one cell.</summary>
    public bool Overlaps(CellRange other) =>
        FirstRow <= other.LastRow && other.FirstRow <= LastRow && FirstColumn <= other.LastColumn && other.FirstColumn <= LastColumn;

    public override string ToString() => CellReference.FormatRange(FirstRow, FirstColumn, LastRow, LastColumn);
}
