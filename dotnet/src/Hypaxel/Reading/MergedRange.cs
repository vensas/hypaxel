namespace Hypaxel;

/// <summary>
/// A merged range of a worksheet, 0-based and inclusive (0, 0 is cell A1), in the order <see cref="Worksheet.MergeCells"/> takes.
/// </summary>
/// <param name="FirstRow">0-based index of the top row.</param>
/// <param name="FirstColumn">0-based index of the left column (A = 0).</param>
/// <param name="LastRow">0-based index of the bottom row.</param>
/// <param name="LastColumn">0-based index of the right column.</param>
public readonly record struct MergedRange(int FirstRow, int FirstColumn, int LastRow, int LastColumn);
