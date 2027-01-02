import * as hypaxel from 'hypaxel/wasm'

const options: hypaxel.ReadOptions = { maxTables: 1, maxMergedRanges: 1 }
const merged = (workbook: hypaxel.Workbook): hypaxel.MergedRange[] => workbook.mergedRanges(0)
void options
void merged

const props = (workbook: hypaxel.Workbook): hypaxel.DocumentProperties => workbook.properties()
const rowsWithProps = (workbook: hypaxel.Workbook): hypaxel.ReadRow[] => workbook.rows(0, { withProperties: true }).toArray()
void props
void rowsWithProps
