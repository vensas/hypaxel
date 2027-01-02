using System.Globalization;

namespace Hypaxel;

/// <summary>Helpers for A1-style cell references.</summary>
/// <remarks>
/// Positions are 0-based like every position in the public API: row 0, column 0 is cell A1, and
/// column 16383 is XFD. A1 strings keep Excel's notation.
/// </remarks>
public static class CellReference
{
    /// <summary>Maximum number of rows in an XLSX worksheet.</summary>
    public const int MaxRows = 1_048_576;

    /// <summary>Maximum number of columns in an XLSX worksheet.</summary>
    public const int MaxColumns = 16_384;

    private static readonly byte[][] s_columnNames = BuildColumnNames();

    private static byte[][] BuildColumnNames()
    {
        // 16384 entries * ~3 bytes: tiny, and avoids any per-cell arithmetic.
        var names = new byte[MaxColumns + 1][];
        names[0] = [];
        Span<byte> tmp = stackalloc byte[3];
        for (var column = 1; column <= MaxColumns; column++)
        {
            var n = column;
            var len = 0;
            while (n > 0)
            {
                n--;
                tmp[2 - len] = (byte)('A' + (n % 26));
                n /= 26;
                len++;
            }

            names[column] = tmp[(3 - len)..].ToArray();
        }

        return names;
    }

    /// <summary>The column letters of a 1-based column number; internal positions are 1-based like the file format.</summary>
    internal static ReadOnlySpan<byte> ColumnNameUtf8(int column) => s_columnNames[column];

    /// <summary>Returns the column letters for a 0-based column index (0 → "A", 26 → "AA", 16383 → "XFD").</summary>
    /// <exception cref="ArgumentOutOfRangeException"><paramref name="column"/> is outside 0 to 16383.</exception>
    public static string ColumnName(int column)
    {
        ValidateColumnIndex(column, nameof(column));
        return System.Text.Encoding.ASCII.GetString(s_columnNames[column + 1]);
    }

    /// <summary>Returns an A1-style reference for a 0-based row and column index (0, 0 → "A1").</summary>
    /// <exception cref="ArgumentOutOfRangeException">The row is outside 0 to 1048575 or the column outside 0 to 16383.</exception>
    public static string ToA1(int row, int column)
    {
        ValidateRowIndex(row, nameof(row));
        ValidateColumnIndex(column, nameof(column));
        return FormatA1(row + 1, column + 1);
    }

    /// <summary>Returns an A1-style range reference for 0-based, inclusive positions, e.g. (0, 0, 9, 2) → "A1:C10".</summary>
    /// <exception cref="ArgumentOutOfRangeException">A row is outside 0 to 1048575 or a column outside 0 to 16383.</exception>
    /// <exception cref="ArgumentException">The range end precedes its start.</exception>
    public static string ToRange(int firstRow, int firstColumn, int lastRow, int lastColumn)
    {
        ValidateRowIndex(firstRow, nameof(firstRow));
        ValidateColumnIndex(firstColumn, nameof(firstColumn));
        ValidateRowIndex(lastRow, nameof(lastRow));
        ValidateColumnIndex(lastColumn, nameof(lastColumn));
        if (lastRow < firstRow || lastColumn < firstColumn)
        {
            throw new ArgumentException("The range end must not precede its start.");
        }

        return FormatRange(firstRow + 1, firstColumn + 1, lastRow + 1, lastColumn + 1);
    }

    /// <summary>Formats a valid 1-based row and column number as an A1-style reference.</summary>
    internal static string FormatA1(int row, int column) =>
        System.Text.Encoding.ASCII.GetString(s_columnNames[column]) + row.ToString(CultureInfo.InvariantCulture);

    /// <summary>Formats a valid range of 1-based row and column numbers, e.g. "A1:C10".</summary>
    internal static string FormatRange(int firstRow, int firstColumn, int lastRow, int lastColumn) =>
        FormatA1(firstRow, firstColumn) + ":" + FormatA1(lastRow, lastColumn);

    /// <summary>Returns an absolute A1-style range reference of 1-based row and column numbers, e.g. "$A$1:$C$10".</summary>
    internal static string ToAbsoluteRange(int firstRow, int firstColumn, int lastRow, int lastColumn)
    {
        return string.Create(
            CultureInfo.InvariantCulture,
            $"${System.Text.Encoding.ASCII.GetString(s_columnNames[firstColumn])}${firstRow}:${System.Text.Encoding.ASCII.GetString(s_columnNames[lastColumn])}${lastRow}");
    }

    /// <summary>Rejects a 0-based row index outside 0 to <see cref="MaxRows"/> - 1.</summary>
    internal static void ValidateRowIndex(int row, string paramName)
    {
        if ((uint)row >= MaxRows)
        {
            throw new ArgumentOutOfRangeException(paramName, row, $"Row index must be between 0 and {MaxRows - 1}.");
        }
    }

    /// <summary>Rejects a 0-based column index outside 0 to <see cref="MaxColumns"/> - 1.</summary>
    internal static void ValidateColumnIndex(int column, string paramName)
    {
        if ((uint)column >= MaxColumns)
        {
            throw new ArgumentOutOfRangeException(paramName, column, $"Column index must be between 0 and {MaxColumns - 1}.");
        }
    }
}
