import * as hypaxel from 'hypaxel'

const workbook: hypaxel.Workbook = hypaxel.openWorkbookSync(new Uint8Array())
const options: hypaxel.ReadOptions = { maxTables: 1, maxTableBytes: 1, maxMergedRanges: 1, maxTokenBytes: 1, maxRowTextBytes: 1 }
const merged: hypaxel.MergedRange[] = workbook.mergedRanges('Sheet1')
const bounds = merged.map((r): [number, number, number, number] => [r.firstRow, r.firstColumn, r.lastRow, r.lastColumn])
void workbook.mergedRanges()
void options
void bounds

const properties: hypaxel.DocumentProperties = workbook.properties()
const created: Date | undefined = properties.created
const revision: hypaxel.CustomPropertyValue | undefined = properties.custom?.Revision
new hypaxel.Writer().setProperties({ title: 't', created: new Date(), custom: { a: 1, b: 'x', c: true, d: new Date() } })
const withProps: hypaxel.SheetRows<hypaxel.ReadRow> = workbook.rows(0, { withProperties: true })
const plain: hypaxel.SheetRows = workbook.rows(0, { skipEmpty: true })
const first: hypaxel.ReadValue[] | undefined = plain.toArray()[0]
const number: number | undefined = withProps.toArray()[0]?.rowNumber
const collected: Promise<hypaxel.ReadRow[]> = hypaxel.readRows('x.xlsx', 0, { withProperties: true })
const values: Promise<hypaxel.ReadValue[][]> = hypaxel.readRows('x.xlsx')
void created
void revision
void first
void number
void collected
void values
const third: hypaxel.ReadValue = withProps.toArray()[0]!.get(3)
void third
