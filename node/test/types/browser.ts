import * as hypaxel from 'hypaxel/wasm'

const options: hypaxel.ReadOptions = { maxTables: 1, maxMergedRanges: 1 }
const merged = (workbook: hypaxel.Workbook): hypaxel.MergedRange[] => workbook.mergedRanges(0)
void options
void merged
