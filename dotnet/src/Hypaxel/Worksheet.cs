using System.Globalization;
using System.Runtime.CompilerServices;
using Hypaxel.Internal;
using Hypaxel.Styling;

namespace Hypaxel;

/// <summary>
/// A worksheet being written. Rows are written strictly top to bottom and cells left to right; every
/// cell is serialized immediately, so memory stays flat no matter how many rows are written.
/// </summary>
/// <remarks>
/// Cell methods are synchronous and only touch in-memory buffers. Call <see cref="EndRowAsync"/> (or
/// <see cref="AddRowAsync(ReadOnlySpan{CellValue}, CancellationToken)"/>) to end rows: those are the
/// points where buffered output is pushed to the destination stream asynchronously.
/// </remarks>
public sealed partial class Worksheet
{
    private const int MaxCellTextLength = 32_767;

    private readonly XlsxWriter _writer;
    private readonly Utf8XmlBuffer _x;
    private readonly byte[] _rowRef = new byte[8];
    private int _rowRefLength;
    private int _row;
    private int _column;
    private int _lastCellColumn;
    private bool _rowOpen;
    private bool _rowExplicit;
    private bool _completed;
    private List<CellRange>? _mergedRanges;
    private (int FirstRow, int FirstColumn, int LastRow, int LastColumn)? _autoFilter;
    private List<TableDefinition>? _tables;
    private readonly int _rowOutlineLevels;

    // Present while the auto-fit sample is held back.
    private ColumnFit? _fit;

    internal Worksheet(XlsxWriter writer, Utf8XmlBuffer buffer, string name, int index, WorksheetOptions? options)
    {
        _writer = writer;
        _x = buffer;
        Name = name;
        Index = index;
        Hidden = options?.Hidden ?? false;
        _rowOutlineLevels = options?.RowOutlineLevels ?? 0;
        WriteHeader(options);
    }

    /// <summary>The worksheet name.</summary>
    public string Name { get; }

    /// <summary>Zero-based position of the worksheet in the workbook.</summary>
    public int Index { get; }

    internal bool Hidden { get; }

    /// <summary>
    /// The number of rows started (or skipped) so far, 0 before the first row. It is also the 0-based index the
    /// next row gets; the current row, if one is open, has index <c>RowCount - 1</c>.
    /// </summary>
    public int RowCount => _row;

    /// <summary>
    /// The number of cells written (or skipped) in the current row so far, 0 at the start of a row. It is also the
    /// 0-based column index the next cell gets.
    /// </summary>
    public int ColumnCount => _column;

    internal (int FirstRow, int FirstColumn, int LastRow, int LastColumn)? AutoFilter => _autoFilter;

    internal List<TableDefinition>? Tables => _tables;

    // ------------------------------------------------------------------ rows

    /// <summary>Starts the next row. Any open row is ended first. A following <c>AddRow</c> fills this row rather than starting another.</summary>
    /// <param name="height">Row height in points, or null for the default height.</param>
    /// <param name="style">Default format for the row's empty cells.</param>
    public void BeginRow(double? height = null, StyleId style = default) => BeginRowCore(_row + 1, height, style, 0, false, false);

    /// <summary>
    /// Starts the row with the given 0-based index (0 is Excel's row 1), which must be at least <see cref="RowCount"/>:
    /// rows are written top to bottom. Any open row is ended first.
    /// </summary>
    /// <exception cref="ArgumentOutOfRangeException"><paramref name="rowIndex"/> is outside 0 to 1048575.</exception>
    /// <exception cref="InvalidOperationException"><paramref name="rowIndex"/> is below <see cref="RowCount"/>.</exception>
    public void BeginRow(int rowIndex, double? height = null, StyleId style = default) =>
        BeginRowCore(ToRowNumber(rowIndex), height, style, 0, false, false);

    /// <summary>Starts the next row with a height, style, outline (grouping) level or hidden state. Any open row is ended first; a following <c>AddRow</c> fills this row.</summary>
    /// <example>
    /// <code>
    /// var sheet = writer.AddWorksheet("Tree", new WorksheetOptions { RowOutlineLevels = 1, OutlineSummaryAbove = true });
    /// await sheet.AddRowAsync("Region North", 300);
    /// sheet.BeginRow(new RowOptions { OutlineLevel = 1 });
    /// await sheet.AddRowAsync("Store A", 120);
    /// </code>
    /// </example>
    public void BeginRow(RowOptions options) => BeginRowWithOptions(_row + 1, options);

    /// <summary>Like <see cref="BeginRow(RowOptions)"/> for the row with the given 0-based index, which must be at least <see cref="RowCount"/>.</summary>
    /// <exception cref="ArgumentOutOfRangeException"><paramref name="rowIndex"/> is outside 0 to 1048575.</exception>
    /// <exception cref="InvalidOperationException"><paramref name="rowIndex"/> is below <see cref="RowCount"/>.</exception>
    public void BeginRow(int rowIndex, RowOptions options)
    {
        ArgumentNullException.ThrowIfNull(options);
        BeginRowWithOptions(ToRowNumber(rowIndex), options);
    }

    private void BeginRowWithOptions(int rowNumber, RowOptions options)
    {
        ArgumentNullException.ThrowIfNull(options);
        if (options.OutlineLevel is < 0 or > 7)
        {
            throw new ArgumentOutOfRangeException(nameof(options), options.OutlineLevel, "Row outline level must be between 0 and 7.");
        }

        if (options.OutlineLevel > _rowOutlineLevels)
        {
            throw new ArgumentOutOfRangeException(
                nameof(options),
                options.OutlineLevel,
                $"Row outline level {options.OutlineLevel} exceeds the worksheet's declared depth of {_rowOutlineLevels}; set WorksheetOptions.RowOutlineLevels when adding the worksheet.");
        }

        BeginRowCore(rowNumber, options.Height, options.Style, options.OutlineLevel, options.Hidden, options.Collapsed);
    }

    /// <summary>Validates a 0-based row index from the public API and converts it to the 1-based number used internally.</summary>
    private static int ToRowNumber(int rowIndex)
    {
        CellReference.ValidateRowIndex(rowIndex, nameof(rowIndex));
        return rowIndex + 1;
    }

    private static ArgumentOutOfRangeException TooManyRows() =>
        new("row", $"A worksheet cannot have more than {CellReference.MaxRows} rows (row indexes 0 to {CellReference.MaxRows - 1}).");

    /// <summary>Starts the row with the 1-based <paramref name="rowNumber"/>.</summary>
    private void BeginRowCore(int rowNumber, double? height, StyleId style, int outlineLevel, bool hidden, bool collapsed)
    {
        EnsureWritable();
        if ((uint)(rowNumber - 1) >= CellReference.MaxRows)
        {
            throw TooManyRows();
        }

        if (rowNumber <= _row)
        {
            throw new InvalidOperationException(
                $"Rows must be written in ascending order. Row index {rowNumber - 1} cannot follow row index {_row - 1}; the next row index is at least {_row}.");
        }

        if (height is < 0 or > 409)
        {
            throw new ArgumentOutOfRangeException(nameof(height), "Row height must be between 0 and 409 points.");
        }

        if (!style.IsDefault)
        {
            _writer.Styles.Validate(style);
        }

        if (_rowOpen)
        {
            CloseRow();
        }

        _row = rowNumber;
        _column = 0;
        _lastCellColumn = 0;
        _rowOpen = true;
        rowNumber.TryFormat(_rowRef, out _rowRefLength, default, CultureInfo.InvariantCulture);

        var x = _x;
        x.WriteRaw("<row r=\""u8);
        x.WriteRaw(_rowRef.AsSpan(0, _rowRefLength));
        x.WriteByte((byte)'"');
        if (height is { } h)
        {
            x.WriteRaw(" ht=\""u8);
            x.Write(h);
            x.WriteRaw("\" customHeight=\"1\""u8);
        }

        if (!style.IsDefault)
        {
            x.WriteRaw(" s=\""u8);
            x.Write(style.Index);
            x.WriteRaw("\" customFormat=\"1\""u8);
        }

        if (hidden)
        {
            x.WriteRaw(" hidden=\"1\""u8);
        }

        if (outlineLevel > 0)
        {
            x.WriteRaw(" outlineLevel=\""u8);
            x.Write(outlineLevel);
            x.WriteByte((byte)'"');
        }

        if (collapsed)
        {
            x.WriteRaw(" collapsed=\"1\""u8);
        }

        x.WriteByte((byte)'>');
        _rowExplicit = true;
    }

    /// <summary>Starts the row for a whole-row write: an explicitly begun row that has no cells yet, otherwise the next one.</summary>
    private void BeginNextRow()
    {
        if (!(_rowOpen && _rowExplicit && _column == 0))
        {
            BeginRowCore(_row + 1, null, default, 0, false, false);
            _rowExplicit = false;
        }
    }

    private int NextRowNumber => _rowOpen && _rowExplicit && _column == 0 ? _row : _row + 1;

    /// <summary>Leaves <paramref name="count"/> empty rows; the next row written will be after them.</summary>
    public void SkipRows(int count)
    {
        ArgumentOutOfRangeException.ThrowIfNegative(count);
        EnsureWritable();
        if (_rowOpen)
        {
            CloseRow();
        }

        if ((uint)(_row + count) > CellReference.MaxRows)
        {
            throw TooManyRows();
        }

        _row += count;
    }

    /// <summary>Ends the current row and pushes buffered output to the destination if the flush threshold is reached.</summary>
    public ValueTask EndRowAsync(CancellationToken cancellationToken = default)
    {
        EndRowCore();
        return _writer.DrainIfNeededAsync(cancellationToken);
    }

    /// <summary>Synchronous variant of <see cref="EndRowAsync"/>; only use with streams that allow synchronous writes.</summary>
    public void EndRow()
    {
        EndRowCore();
        _writer.DrainIfNeeded();
    }

    /// <summary>Writes a complete row: the row begun with <c>BeginRow</c> if it has no cells yet, otherwise the next one.</summary>
    public ValueTask AddRowAsync(params ReadOnlySpan<CellValue> cells) => AddRowAsync(cells, CancellationToken.None);

    /// <summary>Writes a complete row.</summary>
    public ValueTask AddRowAsync(ReadOnlySpan<CellValue> cells, CancellationToken cancellationToken)
    {
        WriteRowCore(cells);
        return _writer.DrainIfNeededAsync(cancellationToken);
    }

    /// <summary>Synchronous variant of <see cref="AddRowAsync(ReadOnlySpan{CellValue}, CancellationToken)"/>.</summary>
    public void AddRow(params ReadOnlySpan<CellValue> cells)
    {
        WriteRowCore(cells);
        _writer.DrainIfNeeded();
    }

    private void WriteRowCore(ReadOnlySpan<CellValue> cells)
    {
        BeginNextRow();
        foreach (ref readonly var cell in cells)
        {
            Write(in cell);
        }

        CloseRow();
    }

    private void EndRowCore()
    {
        EnsureWritable();
        if (!_rowOpen)
        {
            // An empty row: emit nothing, but advance the row counter so the next row lands below it.
            if (_row >= CellReference.MaxRows)
            {
                throw TooManyRows();
            }

            _row++;
            return;
        }

        CloseRow();
    }

    [MethodImpl(MethodImplOptions.AggressiveInlining)]
    private void CloseRow()
    {
        _x.WriteRaw("</row>"u8);
        _rowOpen = false;
        _rowExplicit = false;
        if (_fit is { } fit && fit.RowClosed(_x.Length))
        {
            EndFit();
        }
    }

    // ------------------------------------------------------------------ cells

    /// <summary>Leaves <paramref name="count"/> cells of the current row empty.</summary>
    public void SkipCells(int count = 1)
    {
        ArgumentOutOfRangeException.ThrowIfNegative(count);
        EnsureRow();
        if (_column + count > CellReference.MaxColumns)
        {
            throw new InvalidOperationException($"A row cannot have more than {CellReference.MaxColumns} columns.");
        }

        _column += count;
    }

    /// <summary>Writes a string cell. A null value leaves the cell empty.</summary>
    public void Write(string? value, StyleId style = default)
    {
        if (value is null)
        {
            if (style.IsDefault)
            {
                SkipCells(1);
            }
            else
            {
                WriteBlank(style);
            }

            return;
        }

        WriteString(value, style.Index);
    }

    /// <summary>Writes a numeric cell.</summary>
    public void Write(int value, StyleId style = default) => Write((long)value, style);

    /// <summary>Writes a numeric cell. Values beyond ±2^53 lose precision in Excel; write them as text if exactness matters.</summary>
    public void Write(long value, StyleId style = default)
    {
        var span = BeginCell(style.Index, out var p);
        _fit?.Number(_column, style.Index, value);
        "><v>"u8.CopyTo(span[p..]);
        p += 4;
        value.TryFormat(span[p..], out var written, default, CultureInfo.InvariantCulture);
        p += written;
        "</v></c>"u8.CopyTo(span[p..]);
        _x.Advance(p + 8);
    }

    /// <summary>Writes a numeric cell. NaN and infinities are written as the <c>#NUM!</c> error.</summary>
    public void Write(double value, StyleId style = default)
    {
        var span = BeginCell(style.Index, out var p);
        _fit?.Number(_column, style.Index, value);
        if (!double.IsFinite(value))
        {
            " t=\"e\"><v>#NUM!</v></c>"u8.CopyTo(span[p..]);
            _x.Advance(p + 23);
            return;
        }

        "><v>"u8.CopyTo(span[p..]);
        p += 4;
        p += Utf8XmlBuffer.FormatDouble(value, span[p..]);
        "</v></c>"u8.CopyTo(span[p..]);
        _x.Advance(p + 8);
    }

    /// <summary>Writes a numeric cell.</summary>
    public void Write(float value, StyleId style = default) => Write((double)value, style);

    /// <summary>Writes a numeric cell. Excel stores numbers as doubles (15 significant digits).</summary>
    public void Write(decimal value, StyleId style = default)
    {
        var span = BeginCell(style.Index, out var p);
        _fit?.Number(_column, style.Index, (double)value);
        "><v>"u8.CopyTo(span[p..]);
        p += 4;
        value.TryFormat(span[p..], out var written, default, CultureInfo.InvariantCulture);
        p += written;
        "</v></c>"u8.CopyTo(span[p..]);
        _x.Advance(p + 8);
    }

    /// <summary>Writes a boolean cell.</summary>
    public void Write(bool value, StyleId style = default)
    {
        var span = BeginCell(style.Index, out var p);
        _fit?.Text(_column, style.Index, value ? "TRUE" : "FALSE");
        (value ? " t=\"b\"><v>1</v></c>"u8 : " t=\"b\"><v>0</v></c>"u8).CopyTo(span[p..]);
        _x.Advance(p + 19);
    }

    /// <summary>
    /// Writes a date/time cell. Without a style (or with a style lacking a number format) the
    /// viewer's locale-specific date+time format is applied.
    /// </summary>
    public void Write(DateTime value, StyleId style = default) => WriteTemporal(value.Ticks, ValueFormatKind.DateTime, style.Index);

    /// <summary>Writes a date/time cell using the offset's local clock time (Excel has no time zones).</summary>
    public void Write(DateTimeOffset value, StyleId style = default) => WriteTemporal(value.Ticks, ValueFormatKind.DateTime, style.Index);

    /// <summary>Writes a date cell (locale-specific short date format unless styled).</summary>
    public void Write(DateOnly value, StyleId style = default) =>
        WriteTemporal(value.DayNumber * TimeSpan.TicksPerDay, ValueFormatKind.Date, style.Index);

    /// <summary>Writes a time-of-day cell (h:mm:ss unless styled).</summary>
    public void Write(TimeOnly value, StyleId style = default)
    {
        var index = _writer.Styles.GetValueFormatVariant(style.Index, ValueFormatKind.Time);
        Write(value.Ticks / (double)TimeSpan.TicksPerDay, new StyleId(index));
    }

    /// <summary>Writes a duration cell ([h]:mm:ss unless styled).</summary>
    public void Write(TimeSpan value, StyleId style = default)
    {
        var index = _writer.Styles.GetValueFormatVariant(style.Index, ValueFormatKind.Duration);
        Write(value.Ticks / (double)TimeSpan.TicksPerDay, new StyleId(index));
    }

    /// <summary>Writes a formula cell, e.g. <c>"SUM(A1:A10)"</c> (a leading '=' is optional). Excel computes it on open.</summary>
    public void WriteFormula(string formula, StyleId style = default)
    {
        ArgumentNullException.ThrowIfNull(formula);
        var span = formula.AsSpan();
        if (span.Length > 0 && span[0] == '=')
        {
            span = span[1..];
        }

        _writer.UsesFormulas = true;
        StartCell(style.Index);
        _x.WriteRaw("><f>"u8);
        _x.WriteEscaped(span);
        _x.WriteRaw("</f></c>"u8);
    }

    /// <summary>Writes an empty cell that carries a format (e.g. a border or fill).</summary>
    public void WriteBlank(StyleId style)
    {
        StartCell(style.Index);
        _x.WriteRaw("/>"u8);
    }

    /// <summary>Writes a <see cref="CellValue"/>.</summary>
    public void Write(in CellValue value)
    {
        var style = value.StyleValue;
        switch (value.KindValue)
        {
            case CellValueKind.Empty:
                if (style.IsDefault)
                {
                    SkipCells(1);
                }
                else
                {
                    WriteBlank(style);
                }

                break;
            case CellValueKind.String:
                WriteString(value.Text!, style.Index);
                break;
            case CellValueKind.Number:
                Write(value.Number, style);
                break;
            case CellValueKind.Integer:
                Write(value.Bits, style);
                break;
            case CellValueKind.Boolean:
                Write(value.Number != 0, style);
                break;
            case CellValueKind.DateTime:
                WriteTemporal(value.Bits, ValueFormatKind.DateTime, style.Index);
                break;
            case CellValueKind.Date:
                WriteTemporal(value.Bits, ValueFormatKind.Date, style.Index);
                break;
            case CellValueKind.Time:
                Write(new TimeOnly(value.Bits), style);
                break;
            case CellValueKind.Duration:
                Write(new TimeSpan(value.Bits), style);
                break;
            case CellValueKind.Formula:
                WriteFormula(value.Text!, style);
                break;
            default:
                throw new ArgumentOutOfRangeException(nameof(value));
        }
    }

    /// <summary>
    /// Writes an arbitrary value, dispatching on its runtime type. Unknown types are written using
    /// <see cref="object.ToString"/>. Prefer the typed overloads in hot paths: this one may box.
    /// </summary>
    public void WriteValue(object? value, StyleId style = default)
    {
        switch (value)
        {
            case null: Write((string?)null, style); break;
            case string s: WriteString(s, style.Index); break;
            case int i: Write(i, style); break;
            case long l: Write(l, style); break;
            case double d: Write(d, style); break;
            case decimal m: Write(m, style); break;
            case float f: Write(f, style); break;
            case bool b: Write(b, style); break;
            case DateTime dt: Write(dt, style); break;
            case DateTimeOffset dto: Write(dto, style); break;
            case DateOnly date: Write(date, style); break;
            case TimeOnly time: Write(time, style); break;
            case TimeSpan ts: Write(ts, style); break;
            case short s16: Write(s16, style); break;
            case ushort u16: Write(u16, style); break;
            case byte u8: Write(u8, style); break;
            case sbyte s8: Write(s8, style); break;
            case uint u32: Write(u32, style); break;
            case ulong u64: Write((double)u64, style); break;
            case CellValue cv: Write(style.IsDefault ? cv : cv.WithStyle(style)); break;
            case IFormattable formattable: WriteString(formattable.ToString(null, CultureInfo.InvariantCulture), style.Index); break;
            default: Write(value.ToString(), style); break;
        }
    }

    private void WriteString(string value, int style)
    {
        if (value.Length > MaxCellTextLength)
        {
            throw new ArgumentException($"Cell text cannot exceed {MaxCellTextLength} characters (got {value.Length}).", nameof(value));
        }

        if (_writer.SharedStrings is { } sst)
        {
            var span = BeginCell(style, out var p);
            _fit?.Text(_column, style, value);
            " t=\"s\"><v>"u8.CopyTo(span[p..]);
            p += 10;
            sst.GetOrAdd(value).TryFormat(span[p..], out var written, default, CultureInfo.InvariantCulture);
            p += written;
            "</v></c>"u8.CopyTo(span[p..]);
            _x.Advance(p + 8);
        }
        else
        {
            var x = _x;
            StartCell(style);
            _fit?.Text(_column, style, value);
            x.WriteRaw(" t=\"inlineStr\"><is>"u8);
            CellText.Write(x, value);
            x.WriteRaw("</is></c>"u8);
        }
    }

    private void WriteTemporal(long ticks, ValueFormatKind kind, int style)
    {
        if (!_writer.TryGetSerialDay(ticks, out var day))
        {
            // Outside Excel's date range (before 1900/1904): keep the information as ISO text.
            var text = kind == ValueFormatKind.Date
                ? new DateTime(ticks).ToString("yyyy-MM-dd", CultureInfo.InvariantCulture)
                : new DateTime(ticks).ToString("yyyy-MM-dd'T'HH:mm:ss.FFFFFFF", CultureInfo.InvariantCulture);
            WriteString(text, style);
            return;
        }

        var index = _writer.Styles.GetValueFormatVariant(style, kind);
        var span = BeginCell(index, out var p);
        _fit?.Number(_column, index, day);
        "><v>"u8.CopyTo(span[p..]);
        p += 4;
        p += FormatSerial(day, ticks % TimeSpan.TicksPerDay, span[p..]);
        "</v></c>"u8.CopyTo(span[p..]);
        _x.Advance(p + 8);
    }

    /// <summary>
    /// Formats an Excel date serial using integer arithmetic only: whole days, then up to 10 fractional
    /// digits (1e-10 day ≈ 8.6 µs, well below Excel's millisecond resolution). Much cheaper than the
    /// general shortest-round-trip double formatter.
    /// </summary>
    private static int FormatSerial(long day, long timeTicks, Span<byte> destination)
    {
        // timeTicks / TicksPerDay in units of 1e-10 day, rounded: TicksPerDay = 864e9, so divide by 86.4.
        var fraction = ((timeTicks * 10) + 432) / 864;
        if (fraction >= 10_000_000_000L)
        {
            day++;
            fraction -= 10_000_000_000L;
        }

        day.TryFormat(destination, out var p, default, CultureInfo.InvariantCulture);
        if (fraction == 0)
        {
            return p;
        }

        destination[p++] = (byte)'.';
        var digits = destination.Slice(p, 10);
        for (var i = 9; i >= 0; i--)
        {
            digits[i] = (byte)('0' + (int)(fraction % 10));
            fraction /= 10;
        }

        var length = 10;
        while (digits[length - 1] == (byte)'0')
        {
            length--;
        }

        return p + length;
    }

    // "<c r=\"XFD1048576\" s=\"2147483647\"" + type attribute + "><v>" + longest number + "</v></c>" fits easily.
    private const int CellReserve = 128;

    /// <summary>Opens the cell element in the XML buffer and commits it (the caller writes the rest).</summary>
    private void StartCell(int style)
    {
        BeginCell(style, out var length);
        _x.Advance(length);
    }

    /// <summary>
    /// Writes <c>&lt;c</c>, the cell reference when needed and the style attribute into a span of at
    /// least <see cref="CellReserve"/> bytes, without committing it. <paramref name="length"/> receives
    /// the bytes used; the caller appends the value and calls <see cref="Utf8XmlBuffer.Advance"/>.
    /// </summary>
    [MethodImpl(MethodImplOptions.AggressiveInlining)]
    private Span<byte> BeginCell(int style, out int length)
    {
        EnsureRow();
        var column = ++_column;
        if (column > CellReference.MaxColumns)
        {
            _column--;
            throw new InvalidOperationException($"A row cannot have more than {CellReference.MaxColumns} columns.");
        }

        if (style != 0 && (uint)style >= (uint)_writer.Styles.Count)
        {
            _column--;
            throw new ArgumentException("The style id does not belong to this writer.", nameof(style));
        }

        var span = _x.GetSpan(CellReserve);
        int p;
        if (column == _lastCellColumn + 1 && !_writer.WriteCellReferences)
        {
            // References are optional; readers infer consecutive cells. This trims ~20% off the XML.
            span[0] = (byte)'<';
            span[1] = (byte)'c';
            p = 2;
        }
        else
        {
            "<c r=\""u8.CopyTo(span);
            p = 6;
            var name = CellReference.ColumnNameUtf8(column);
            name.CopyTo(span[p..]);
            p += name.Length;
            _rowRef.AsSpan(0, _rowRefLength).CopyTo(span[p..]);
            p += _rowRefLength;
            span[p++] = (byte)'"';
        }

        _lastCellColumn = column;
        if (style != 0)
        {
            " s=\""u8.CopyTo(span[p..]);
            p += 4;
            style.TryFormat(span[p..], out var written, default, CultureInfo.InvariantCulture);
            p += written;
            span[p++] = (byte)'"';
        }

        length = p;
        return span;
    }

    [MethodImpl(MethodImplOptions.AggressiveInlining)]
    private void EnsureRow()
    {
        if (!_rowOpen)
        {
            BeginNextRow();
        }
    }

    // ------------------------------------------------------------------ sheet features

    /// <summary>
    /// Merges a rectangular range of cells given by 0-based, inclusive positions: <c>MergeCells(0, 0, 0, 2)</c> merges
    /// A1:C1. Ranges must not overlap a table. The range may include rows that are written later.
    /// </summary>
    /// <exception cref="ArgumentOutOfRangeException">A row is outside 0 to 1048575 or a column outside 0 to 16383.</exception>
    /// <exception cref="ArgumentException">The range end precedes its start, or the range is a single cell.</exception>
    /// <exception cref="InvalidOperationException">The range overlaps a table.</exception>
    public void MergeCells(int firstRow, int firstColumn, int lastRow, int lastColumn)
    {
        EnsureNotCompleted();
        var range = CellRange.FromIndexes(firstRow, firstColumn, lastRow, lastColumn);
        if (firstRow == lastRow && firstColumn == lastColumn)
        {
            throw new ArgumentException("A merged range must span more than one cell.");
        }

        if (OverlapsTable(range))
        {
            throw new InvalidOperationException("Merged cells cannot overlap a table.");
        }

        (_mergedRanges ??= []).Add(range);
    }

    /// <summary>
    /// Adds an auto filter (drop-down filter buttons) to a range, given by 0-based, inclusive positions, whose first
    /// row is the header: <c>SetAutoFilter(0, 0, 99, 3)</c> filters A1:D100. The range cannot overlap a table, which
    /// has its own filter.
    /// </summary>
    /// <exception cref="ArgumentOutOfRangeException">A row is outside 0 to 1048575 or a column outside 0 to 16383.</exception>
    /// <exception cref="ArgumentException">The range end precedes its start.</exception>
    /// <exception cref="InvalidOperationException">The range overlaps a table.</exception>
    public void SetAutoFilter(int firstRow, int firstColumn, int lastRow, int lastColumn)
    {
        EnsureNotCompleted();
        SetAutoFilterCore(CellRange.FromIndexes(firstRow, firstColumn, lastRow, lastColumn));
    }

    private void SetAutoFilterCore(CellRange range)
    {
        if (OverlapsTable(range))
        {
            throw new InvalidOperationException("A worksheet auto filter cannot overlap a table (tables have their own filter).");
        }

        _autoFilter = (range.FirstRow, range.FirstColumn, range.LastRow, range.LastColumn);
    }

    /// <summary>
    /// Turns a range of this worksheet into an Excel table (see <see cref="ExcelTable"/>). The range may
    /// include rows that are written later; it is recorded now and written when the worksheet completes.
    /// </summary>
    /// <exception cref="ArgumentException">The table is invalid, or its name is already used in the workbook.</exception>
    /// <exception cref="InvalidOperationException">The range overlaps another table, merged cells or the worksheet auto filter.</exception>
    public void AddTable(ExcelTable table)
    {
        EnsureNotCompleted();
        var definition = TableDefinition.Create(table, _writer.TableCount + 1, _writer.IsTableNameTaken);
        var range = definition.Range;
        if (OverlapsTable(range))
        {
            throw new InvalidOperationException("Tables cannot overlap each other.");
        }

        if (_mergedRanges is not null && _mergedRanges.Exists(m => m.Overlaps(range)))
        {
            throw new InvalidOperationException("A table cannot overlap merged cells.");
        }

        if (_autoFilter is { } f && new CellRange(f.FirstRow, f.FirstColumn, f.LastRow, f.LastColumn).Overlaps(range))
        {
            throw new InvalidOperationException("A table cannot overlap the worksheet auto filter (tables have their own filter).");
        }

        _writer.RegisterTable(definition.Name);
        (_tables ??= []).Add(definition);
    }

    private bool OverlapsTable(CellRange range) => _tables is not null && _tables.Exists(t => t.Range.Overlaps(range));

    // ------------------------------------------------------------------ serialization

    private void WriteHeader(WorksheetOptions? options)
    {
        var x = _x;
        if (options?.AutoFit is not null)
        {
            x.Hold();
        }

        x.WriteRaw(Xml.Declaration);
        x.WriteRaw("<worksheet xmlns=\""u8);
        x.WriteRaw(Xml.SpreadsheetMlNamespace);
        x.WriteRaw("\" xmlns:r=\""u8);
        x.WriteRaw(Xml.RelationshipsNamespace);
        x.WriteRaw("\">"u8);

        if (options is not null && (options.TabColor is not null || options.OutlineSummaryAbove))
        {
            x.WriteRaw("<sheetPr>"u8);
            if (options.TabColor is { } tab)
            {
                x.WriteRaw("<tabColor rgb=\""u8);
                x.WriteEscaped(tab.ToArgbHex());
                x.WriteRaw("\"/>"u8);
            }

            if (options.OutlineSummaryAbove)
            {
                x.WriteRaw("<outlinePr summaryBelow=\"0\"/>"u8);
            }

            x.WriteRaw("</sheetPr>"u8);
        }

        x.WriteRaw("<sheetViews><sheetView workbookViewId=\"0\""u8);
        if (Index == 0)
        {
            x.WriteRaw(" tabSelected=\"1\""u8);
        }

        if (options is { ShowGridLines: false })
        {
            x.WriteRaw(" showGridLines=\"0\""u8);
        }

        var frozenRows = options?.FrozenRows ?? 0;
        var frozenColumns = options?.FrozenColumns ?? 0;
        if (frozenRows > 0 || frozenColumns > 0)
        {
            var pane = (frozenRows > 0, frozenColumns > 0) switch
            {
                (true, true) => "bottomRight"u8,
                (true, false) => "bottomLeft"u8,
                _ => "topRight"u8,
            };

            x.WriteRaw("><pane"u8);
            if (frozenColumns > 0)
            {
                x.WriteRaw(" xSplit=\""u8);
                x.Write(frozenColumns);
                x.WriteByte((byte)'"');
            }

            if (frozenRows > 0)
            {
                x.WriteRaw(" ySplit=\""u8);
                x.Write(frozenRows);
                x.WriteByte((byte)'"');
            }

            x.WriteRaw(" topLeftCell=\""u8);
            x.WriteRaw(CellReference.ColumnNameUtf8(frozenColumns + 1));
            x.Write(frozenRows + 1);
            x.WriteRaw("\" activePane=\""u8);
            x.WriteRaw(pane);
            x.WriteRaw("\" state=\"frozen\"/><selection pane=\""u8);
            x.WriteRaw(pane);
            x.WriteRaw("\"/></sheetView></sheetViews>"u8);
        }
        else
        {
            x.WriteRaw("/></sheetViews>"u8);
        }

        x.WriteRaw("<sheetFormatPr defaultRowHeight=\"15\""u8);
        if (_rowOutlineLevels > 0)
        {
            x.WriteRaw(" outlineLevelRow=\""u8);
            x.Write(_rowOutlineLevels);
            x.WriteByte((byte)'"');
        }

        x.WriteRaw("/>"u8);

        if (options?.AutoFit is { } autoFit)
        {
            // <cols> is inserted here once the sample has been measured.
            // ColumnFit works with 1-based column numbers, like the rest of the writer's internals.
            SortedDictionary<int, ColumnDefinition>? columns = null;
            foreach (var (column, definition) in options.Columns)
            {
                (columns ??= [])[column + 1] = definition;
            }

            _fit = new ColumnFit(_writer.Styles, autoFit, columns, x.Length);
        }
        else if (options is { Columns.Count: > 0 })
        {
            x.WriteRaw("<cols>"u8);
            foreach (var (column, definition) in options.Columns)
            {
                WriteColumn(x, column + 1, definition.Width, definition.Style, definition.Hidden);
            }

            x.WriteRaw("</cols>"u8);
        }

        x.WriteRaw("<sheetData>"u8);
    }

    /// <summary>Writes a <c>&lt;col&gt;</c> element for the 1-based <paramref name="column"/>.</summary>
    internal static void WriteColumn(Utf8XmlBuffer x, int column, double? width, StyleId style, bool hidden)
    {
        x.WriteRaw("<col min=\""u8);
        x.Write(column);
        x.WriteRaw("\" max=\""u8);
        x.Write(column);
        x.WriteRaw("\" width=\""u8);
        x.Write(width is { } w ? Math.Clamp(w, 0, 255) : 9.140625);
        x.WriteByte((byte)'"');
        if (width is not null)
        {
            x.WriteRaw(" customWidth=\"1\""u8);
        }

        if (!style.IsDefault)
        {
            x.WriteRaw(" style=\""u8);
            x.Write(style.Index);
            x.WriteByte((byte)'"');
        }

        if (hidden)
        {
            x.WriteRaw(" hidden=\"1\""u8);
        }

        x.WriteRaw("/>"u8);
    }

    /// <summary>Inserts the fitted <c>&lt;cols&gt;</c> into the held-back XML and resumes streaming.</summary>
    private void EndFit()
    {
        var fit = _fit!;
        _fit = null;
        using var cols = new Utf8XmlBuffer(1024);
        cols.Hold();
        fit.WriteColumns(cols);
        _x.Insert(fit.ColsAt, cols.WrittenSpan);
        _x.Release();
    }

    internal void Complete()
    {
        if (_completed)
        {
            return;
        }

        if (_rowOpen)
        {
            CloseRow();
        }

        if (_fit is not null)
        {
            EndFit();
        }

        var x = _x;
        x.WriteRaw("</sheetData>"u8);
        if (_autoFilter is { } f)
        {
            x.WriteRaw("<autoFilter ref=\""u8);
            x.WriteEscaped(CellReference.FormatRange(f.FirstRow, f.FirstColumn, f.LastRow, f.LastColumn));
            x.WriteRaw("\"/>"u8);
        }

        if (_mergedRanges is { Count: > 0 } merges)
        {
            x.WriteRaw("<mergeCells count=\""u8);
            x.Write(merges.Count);
            x.WriteRaw("\">"u8);
            foreach (var range in merges)
            {
                x.WriteRaw("<mergeCell ref=\""u8);
                x.WriteEscaped(range.ToString());
                x.WriteRaw("\"/>"u8);
            }

            x.WriteRaw("</mergeCells>"u8);
        }

        x.WriteRaw("<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>"u8);
        if (_tables is { Count: > 0 } tables)
        {
            x.WriteRaw("<tableParts count=\""u8);
            x.Write(tables.Count);
            x.WriteRaw("\">"u8);
            for (var i = 1; i <= tables.Count; i++)
            {
                x.WriteRaw("<tablePart r:id=\"rId"u8);
                x.Write(i);
                x.WriteRaw("\"/>"u8);
            }

            x.WriteRaw("</tableParts>"u8);
        }

        x.WriteRaw("</worksheet>"u8);
        _completed = true;
    }

    private void EnsureWritable()
    {
        EnsureNotCompleted();
        _writer.EnsureCurrent(this);
    }

    private void EnsureNotCompleted()
    {
        if (_completed)
        {
            throw new InvalidOperationException($"Worksheet '{Name}' is complete; worksheets are written one at a time and cannot be reopened.");
        }
    }
}
