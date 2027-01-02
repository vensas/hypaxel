namespace Hypaxel;

/// <summary>
/// A merged range of a worksheet, 1-based and inclusive, in the order <see cref="Worksheet.MergeCells"/> takes.
/// </summary>
/// <param name="FirstRow">The top row.</param>
/// <param name="FirstColumn">The left column.</param>
/// <param name="LastRow">The bottom row.</param>
/// <param name="LastColumn">The right column.</param>
public readonly record struct MergedRange(int FirstRow, int FirstColumn, int LastRow, int LastColumn);
