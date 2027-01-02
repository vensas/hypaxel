<?php

declare(strict_types=1);

namespace Vensas\Hypaxel;

/**
 * An Excel table (a named, styled range with a header row and filter buttons), added with
 * {@see Worksheet::addTable()}.
 *
 * With a header row (the default), `$columns` must list the header texts exactly as written in the
 * range's first row: Excel identifies table columns by those names and repairs the file otherwise.
 *
 *     $sheet->writeRow(['Product', 'Units']);
 *     $sheet->writeRows([['Widget', 3], ['Gadget', 5]]);
 *     $sheet->addTable(new Table(0, 0, $sheet->rowCount() - 1, 1, name: 'Orders', columns: ['Product', 'Units'])); // A1:B3
 */
final readonly class Table
{
    public TableStyle $style;

    /**
     * @param int          $firstRow             0-based row index (0 is Excel row 1); all four corners are 0-based and inclusive
     * @param int          $firstColumn          0-based column index (0 is column A)
     * @param int          $lastRow              0-based row index, at most 1048575
     * @param int          $lastColumn           0-based column index, at most 16383
     * @param string|null  $name                 workbook-unique name used in structured references; `null` gives `Table1`, `Table2`, ...
     * @param list<string> $columns              column names; required with a header row, otherwise `Column1`, `Column2`, ... by default
     * @param bool         $headerRow            the first row of the range holds the column names
     * @param bool         $autoFilter           filter buttons in the header row
     * @param bool         $rowStripes           banded rows
     * @param bool         $columnStripes        banded columns
     * @param bool         $highlightFirstColumn emphasize the first column
     * @param bool         $highlightLastColumn  emphasize the last column
     */
    public function __construct(
        public int $firstRow,
        public int $firstColumn,
        public int $lastRow,
        public int $lastColumn,
        public ?string $name = null,
        public array $columns = [],
        ?TableStyle $style = null,
        public bool $headerRow = true,
        public bool $autoFilter = true,
        public bool $rowStripes = true,
        public bool $columnStripes = false,
        public bool $highlightFirstColumn = false,
        public bool $highlightLastColumn = false,
    ) {
        $this->style = $style ?? TableStyle::default();
    }
}
