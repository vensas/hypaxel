import * as hypaxel from 'hypaxel'

const workbook: hypaxel.Workbook = hypaxel.openWorkbookSync(new Uint8Array())
const options: hypaxel.ReadOptions = { maxTables: 1, maxTableBytes: 1, maxMergedRanges: 1, maxTokenBytes: 1, maxRowTextBytes: 1 }
const merged: hypaxel.MergedRange[] = workbook.mergedRanges('Sheet1')
const bounds = merged.map((r): [number, number, number, number] => [r.firstRow, r.firstColumn, r.lastRow, r.lastColumn])
void workbook.mergedRanges()
void options
void bounds
