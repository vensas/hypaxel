/// <reference lib="esnext.disposable" preserve="true" />
/**
 * Platform-neutral reading API, shared by the Node.js entry (native engine) and the browser entry
 * (WebAssembly engine). It uses no Node.js APIs.
 */
import {
  type CustomPropertyValue,
  type DocumentProperties,
  type EngineReadOptions,
  type EngineRows,
  type EngineWorkbook,
  PROPERTY_TEXT_KEYS,
  type TableOptions,
  XlsxError,
  currentEngine,
  guard,
} from './core.js'

/**
 * A cell value as read: text, a number, a boolean, a `Date` for cells formatted as a date, date
 * and time or time of day, elapsed milliseconds (a number) for `[h]:mm` durations, an error such
 * as `'#N/A'` as text, or `null` for an empty cell.
 */
export type ReadValue = string | number | boolean | Date | null

/** A sheet by name (matched exactly, then ignoring case) or 0-based index (negative counts from the end). */
export type SheetRef = string | number

export interface SheetInfo {
  readonly name: string
  readonly visible: 'visible' | 'hidden' | 'veryHidden'
  /** A chart sheet has no cells. */
  readonly kind: 'worksheet' | 'chartsheet' | 'other'
}

export interface ReadOptions {
  /**
   * Largest amount of text the shared string table may hold, in bytes (default 1 GiB). The table is
   * the one part of a workbook held in memory while rows stream; lower it for untrusted uploads.
   */
  maxSharedStringsBytes?: number
  /** Most tables read from one worksheet by {@link Workbook.tables} (default 4,096). */
  maxTables?: number
  /**
   * Most bytes of names held for the tables of one worksheet (default 64 MiB): table, column and
   * custom style names, counting 32 bytes per column on top of its name.
   */
  maxTableBytes?: number
  /** Most merged ranges read from one worksheet by {@link Workbook.mergedRanges} (default 1,048,576). */
  maxMergedRanges?: number
  /**
   * Largest single XML token, such as a tag with its attributes or a run of text, in bytes
   * (default 16 MiB). Values below 64 KiB count as 64 KiB.
   */
  maxTokenBytes?: number
  /** Most bytes of text one row may hold (default 256 MiB). */
  maxRowTextBytes?: number
  /**
   * Rows that the file stores without any value (a spacer row with a height, an empty hidden row)
   * read as `[]`, like missing rows. With this option {@link SheetRows} also reports their
   * `outlineLevel`, `hidden`, `collapsed` and `height`, and such rows after the last value are
   * returned too. `skipEmpty` still drops them.
   */
  includeEmptyRows?: boolean
  /**
   * Excel stores dates without a time zone. `'local'` (default) returns a `Date` with that wall-clock
   * time in the local time zone, `'utc'` in UTC. Matches the writer's `dates` option.
   */
  dates?: 'local' | 'utc'
}

export interface RowsOptions {
  /**
   * Leave out rows without values. By default they are returned as `[]`, so the row at index `i`
   * is Excel row `i + 1`.
   */
  skipEmpty?: boolean
  /**
   * Return each row as a {@link ReadRow} that carries its number, outline level, hidden and
   * collapsed flags and height along with its values, so collected rows keep them.
   */
  withProperties?: boolean
}

/** {@link RowsOptions} that return {@link ReadRow} objects. */
export type RowsWithPropertiesOptions = RowsOptions & { withProperties: true }

/** A row with its properties, returned when {@link RowsOptions.withProperties} is set. */
export interface ReadRow {
  /** The cell values: element `i` is the value in column `i + 1`. */
  readonly values: ReadValue[]
  /**
   * The value in a 1-based column (1 = A), as the Rust, .NET, Go and Java readers take it, or
   * `null` if the cell is empty or the column is below 1 or beyond the last value.
   */
  get(column: number): ReadValue
  /** 1-based row number. */
  readonly rowNumber: number
  /** Outline (grouping) level, 0–7. */
  readonly outlineLevel: number
  readonly hidden: boolean
  /** True for the summary row of a collapsed group. */
  readonly collapsed: boolean
  /** Height in points, or `undefined` if the row stores none. */
  readonly height: number | undefined
}


export interface RecordsOptions {
  /** 1-based row that holds the column names. Default 1. */
  headerRow?: number
}

/** An Excel table as read. Pass its fields to the writer's `addTable` to write the same table. */
export interface ReadTable {
  readonly firstRow: number
  readonly firstColumn: number
  readonly lastRow: number
  readonly lastColumn: number
  /**
   * The table's settings, complete. `style` is the style's name as stored, built-in or custom, or
   * `'none'`.
   */
  readonly options: Readonly<Required<TableOptions>>
}

/** A range of merged cells (1-based, inclusive): the arguments of the writer's `mergeCells`. */
export interface MergedRange {
  readonly firstRow: number
  readonly firstColumn: number
  readonly lastRow: number
  readonly lastColumn: number
}

/** A run of adjacent columns (1-based, inclusive) that share one width and hidden flag. */
export interface ColumnWidth {
  readonly firstColumn: number
  readonly lastColumn: number
  /** Width in characters of the default font; `undefined` when the file stores none (a hidden column, for example). */
  readonly width: number | undefined
  /** True if the file sets the hidden flag. */
  readonly hidden: boolean
  /** False if the columns are hidden or have a width of 0; Excel shows neither. */
  readonly visible: boolean
}

/** Worksheet settings stored ahead of the rows. See {@link SheetRows.layout}. */
export class SheetLayout {
  /** @internal */
  constructor(
    /** The column widths the sheet defines, explicit and auto-fitted alike, and the hidden columns. */
    readonly columnWidths: readonly ColumnWidth[],
    /** True if summary rows sit above their groups. */
    readonly outlineSummaryAbove: boolean,
    /** The deepest row outline level the sheet declares (0 without grouping). */
    readonly rowOutlineLevels: number,
  ) {}

  /** The width of a 1-based column, or `undefined` if the sheet leaves it at the default. */
  columnWidth(column: number): number | undefined {
    return this.columnWidths.find((c) => c.firstColumn <= column && column <= c.lastColumn)?.width
  }

  /** True if a 1-based column is hidden. */
  columnHidden(column: number): boolean {
    return this.columnWidths.find((c) => c.firstColumn <= column && column <= c.lastColumn)?.hidden ?? false
  }

  /** False if a 1-based column is hidden or has a width of 0. */
  columnVisible(column: number): boolean {
    return this.columnWidths.find((c) => c.firstColumn <= column && column <= c.lastColumn)?.visible ?? true
  }
}

/** Shared by every {@link ReadRow}, so a row carries its data and no per-row functions. */
const readRowPrototype = {
  get(this: { values: ReadValue[] }, column: number): ReadValue {
    return Number.isInteger(column) && column >= 1 ? (this.values[column - 1] ?? null) : null
  },
}

/** A sheet's rows as records, keyed by the header row. */
export type ReadRecord = Record<string, ReadValue>

const TAG_ROW = 1
const TAG_SKIP = 2
const TAG_NUMBER = 3
const TAG_STRING = 4
const TAG_TRUE = 5
const TAG_FALSE = 6
const TAG_DATE = 7
const TAG_DURATION = 8
const TAG_ERROR = 9
const TAG_SHARED_NEW = 10
const TAG_SHARED = 11
const TAG_COPY = 12
const TAG_LAYOUT = 13
const TAG_ROW_PROPS = 14

const COLUMN_HIDDEN = 1
const COLUMN_VISIBLE = 1 << 1

const PROP_LEVEL = 0b111
const PROP_HIDDEN = 1 << 3
const PROP_COLLAPSED = 1 << 4
const PROP_HEIGHT = 1 << 5

/** Must equal `STRING_SLOTS` in `node/engine/src/read.rs`. */
const STRING_SLOTS = 4096
const ASCII_FAST_PATH_LENGTH = 24

function localDate(wallClock: number): Date {
  const utc = new Date(wallClock)
  return new Date(
    utc.getUTCFullYear(),
    utc.getUTCMonth(),
    utc.getUTCDate(),
    utc.getUTCHours(),
    utc.getUTCMinutes(),
    utc.getUTCSeconds(),
    utc.getUTCMilliseconds(),
  )
}

/**
 * The rows of one sheet, read lazily. Iterate it with `for...of` (synchronous) or `for await...of`
 * (on Node.js, batches are then read on the libuv thread pool and the event loop stays free). Each
 * row is an array whose element `i` is the value in column `i + 1`; it ends at the row's last value.
 * {@link rowNumber}, {@link outlineLevel}, {@link hidden}, {@link collapsed} and {@link height}
 * describe the row returned last.
 *
 * Memory stays bounded by the workbook's shared string table and one batch of rows, however long
 * the sheet. Stopping early (`break`) releases the sheet.
 */
export class SheetRows<T = ReadValue[]> implements IterableIterator<T>, AsyncIterable<T> {
  /** Same as `close()`, for `using`. Present where the runtime defines `Symbol.dispose`. */
  declare [Symbol.dispose]: () => void
  readonly #decodeUtf8: (buffer: Uint8Array, start: number, end: number) => string
  readonly #utc: boolean
  readonly #skipEmpty: boolean
  readonly #withProperties: boolean
  readonly #strings: string[] = new Array<string>(STRING_SLOTS)
  #rows: EngineRows | undefined
  #batch: Uint8Array = new Uint8Array(0)
  #view: DataView = new DataView(this.#batch.buffer)
  #position = 0
  #emitted = 0
  #pending: ReadValue[] | undefined
  #pendingNumber = 0
  #pendingProps = 0
  #pendingHeight: number | undefined
  #props = 0
  #height: number | undefined
  #layout: SheetLayout | undefined
  /** Why the sheet could not be opened or its layout read; thrown again by every later call. */
  #layoutError: XlsxError | undefined
  #reading = false

  /** @internal */
  constructor(rows: EngineRows, utc: boolean, skipEmpty: boolean, withProperties = false) {
    this.#rows = rows
    this.#utc = utc
    this.#skipEmpty = skipEmpty
    this.#withProperties = withProperties
    this.#decodeUtf8 = currentEngine().decodeUtf8
  }

  [Symbol.iterator](): this {
    return this
  }

  [Symbol.asyncIterator](): AsyncIterator<T> {
    return {
      next: () => this.nextAsync(),
      return: async () => this.return(),
    }
  }

  /** 1-based number of the row returned last (0 before the first row). */
  get rowNumber(): number {
    return this.#emitted
  }

  /** Outline (grouping) level of the row returned last, 0–7. */
  get outlineLevel(): number {
    return this.#props & PROP_LEVEL
  }

  /** True if the row returned last is hidden. */
  get hidden(): boolean {
    return (this.#props & PROP_HIDDEN) !== 0
  }

  /** True if the row returned last is the summary row of a collapsed group. */
  get collapsed(): boolean {
    return (this.#props & PROP_COLLAPSED) !== 0
  }

  /** Height in points of the row returned last, or `undefined` if the row stores none. */
  get height(): number | undefined {
    return this.#height
  }

  /**
   * The sheet's column widths and outline settings. They precede the rows in the file, so this
   * can be called before the first row is read; it then reads the first batch on the calling thread.
   * If the sheet cannot be opened or its layout read, this, {@link layoutAsync}, {@link next} and
   * {@link nextAsync} throw that error from then on.
   */
  layout(): SheetLayout {
    this.#idle()
    const rows = this.#rows
    if (this.#layout === undefined && rows !== undefined) this.#load(rows, this.#fetch(() => rows.next()))
    return this.#known()
  }

  /** Like {@link layout}, but reads off the main thread where the engine can. */
  async layoutAsync(): Promise<SheetLayout> {
    this.#idle()
    const rows = this.#rows
    if (this.#layout === undefined && rows !== undefined) this.#load(rows, await this.#fetchAsync(rows))
    return this.#known()
  }

  /** The next row, reading a batch on the calling thread when needed. */
  next(): IteratorResult<T, undefined> {
    this.#idle()
    for (;;) {
      const row = this.#take()
      if (row !== undefined) return { done: false, value: this.#wrap(row) }
      const rows = this.#rows
      if (rows === undefined) return this.#ended()
      this.#load(rows, this.#fetch(() => rows.next()))
    }
  }

  /** The next row, reading a batch off the main thread where the engine can. */
  async nextAsync(): Promise<IteratorResult<T, undefined>> {
    this.#idle()
    for (;;) {
      const row = this.#take()
      if (row !== undefined) return { done: false, value: this.#wrap(row) }
      const rows = this.#rows
      if (rows === undefined) return this.#ended()
      this.#load(rows, await this.#fetchAsync(rows))
    }
  }

  /** Stops reading and releases the sheet. */
  return(): IteratorResult<T, undefined> {
    this.close()
    return { done: true, value: undefined }
  }

  /** Stops reading and releases the sheet. */
  close(): void {
    const rows = this.#rows
    this.#rows = undefined
    this.#pending = undefined
    this.#batch = new Uint8Array(0)
    this.#view = new DataView(this.#batch.buffer)
    this.#strings.fill(undefined as unknown as string)
    this.#position = 0
    if (rows !== undefined && !this.#reading) rows.close()
  }

  /** Reads the remaining rows into an array. */
  toArray(): T[] {
    return Array.from(this)
  }

  #wrap(values: ReadValue[]): T {
    if (!this.#withProperties) return values as T
    const props = this.#props
    return Object.freeze(Object.assign(Object.create(readRowPrototype) as object, {
      values,
      rowNumber: this.#emitted,
      outlineLevel: props & PROP_LEVEL,
      hidden: (props & PROP_HIDDEN) !== 0,
      collapsed: (props & PROP_COLLAPSED) !== 0,
      height: this.#height,
    })) as T
  }

  #idle(): void {
    if (this.#reading) throw new XlsxError('the next rows are already being read; await the pending call first')
  }

  #fetch(read: () => Uint8Array | null | undefined): Uint8Array | null | undefined {
    try {
      return guard(read)
    } catch (error) {
      throw this.#failed(error)
    }
  }

  async #fetchAsync(rows: EngineRows): Promise<Uint8Array | null | undefined> {
    if (rows.nextAsync === undefined) return this.#fetch(() => rows.next())
    this.#reading = true
    try {
      return await rows.nextAsync()
    } catch (error) {
      throw this.#failed(error)
    } finally {
      this.#reading = false
    }
  }

  /** Stops reading after a failure; a failure before the layout arrived is kept and thrown again. */
  #failed(error: unknown): XlsxError {
    this.#rows = undefined
    const failure = error instanceof XlsxError ? error : new XlsxError(error instanceof Error ? error.message : String(error))
    if (this.#layout === undefined) this.#layoutError = failure
    return failure
  }

  #ended(): IteratorResult<T, undefined> {
    if (this.#layoutError !== undefined) throw this.#layoutError
    return { done: true, value: undefined }
  }

  #known(): SheetLayout {
    if (this.#layoutError !== undefined) throw this.#layoutError
    if (this.#layout === undefined) throw new XlsxError('the rows were closed before the sheet layout was read')
    return this.#layout
  }

  #load(rows: EngineRows, batch: Uint8Array | null | undefined): void {
    if (this.#rows !== rows) {
      rows.close()
      return
    }
    if (batch === null || batch === undefined) {
      this.#rows = undefined
      return
    }
    this.#batch = batch
    this.#view = new DataView(batch.buffer, batch.byteOffset, batch.byteLength)
    this.#position = batch[0] === TAG_LAYOUT ? this.#decodeLayout() : 0
  }

  #decodeLayout(): number {
    const view = this.#view
    const count = view.getUint32(3, true)
    const widths: ColumnWidth[] = []
    let p = 7
    for (let i = 0; i < count; i++, p += 17) {
      const width = view.getFloat64(p + 8, true)
      const flags = view.getUint8(p + 16)
      widths.push(
        Object.freeze({
          firstColumn: view.getUint32(p, true),
          lastColumn: view.getUint32(p + 4, true),
          width: Number.isNaN(width) ? undefined : width,
          hidden: (flags & COLUMN_HIDDEN) !== 0,
          visible: (flags & COLUMN_VISIBLE) !== 0,
        }),
      )
    }
    this.#layout = new SheetLayout(Object.freeze(widths), view.getUint8(1) === 1, view.getUint8(2))
    return p
  }

  #take(): ReadValue[] | undefined {
    while (this.#pending === undefined) {
      if (this.#position >= this.#batch.length) return undefined
      this.#decodeRow()
      if (this.#skipEmpty && this.#pending!.length === 0) this.#pending = undefined
    }
    const number = this.#pendingNumber
    if (this.#skipEmpty || this.#emitted + 1 >= number) {
      const row = this.#pending
      this.#pending = undefined
      this.#emitted = number
      this.#props = this.#pendingProps
      this.#height = this.#pendingHeight
      return row
    }
    this.#emitted++
    this.#props = 0
    this.#height = undefined
    return []
  }

  #decodeRow(): void {
    const buffer = this.#batch
    const view = this.#view
    let p = this.#position
    let props = 0
    let height: number | undefined
    if (buffer[p] === TAG_ROW_PROPS) {
      props = buffer[p + 1]!
      p += 2
      if ((props & PROP_HEIGHT) !== 0) {
        height = view.getFloat64(p, true)
        p += 8
      }
    }
    if (buffer[p] !== TAG_ROW) throw new XlsxError('the engine returned a corrupt row batch')
    const number = view.getUint32(p + 1, true)
    const width = view.getUint32(p + 5, true)
    p += 9
    const row: ReadValue[] = []
    while (row.length < width) {
      switch (buffer[p++]) {
        case TAG_SKIP: {
          let count = view.getUint32(p, true)
          p += 4
          while (count-- > 0) row.push(null)
          break
        }
        case TAG_NUMBER:
        case TAG_DURATION:
          row.push(view.getFloat64(p, true))
          p += 8
          break
        case TAG_STRING:
        case TAG_ERROR: {
          const length = view.getUint32(p, true)
          p += 4
          row.push(this.#text(buffer, p, length))
          p += length
          break
        }
        case TAG_SHARED_NEW: {
          const index = view.getUint32(p, true)
          const length = view.getUint32(p + 4, true)
          p += 8
          const text = this.#text(buffer, p, length)
          p += length
          this.#strings[index % STRING_SLOTS] = text
          row.push(text)
          break
        }
        case TAG_SHARED:
          row.push(this.#strings[view.getUint32(p, true) % STRING_SLOTS]!)
          p += 4
          break
        case TAG_COPY:
          row.push(row[view.getUint32(p, true)]!)
          p += 4
          break
        case TAG_TRUE:
          row.push(true)
          break
        case TAG_FALSE:
          row.push(false)
          break
        case TAG_DATE: {
          const wallClock = view.getFloat64(p, true)
          p += 8
          row.push(this.#utc ? new Date(wallClock) : localDate(wallClock))
          break
        }
        default:
          throw new XlsxError('the engine returned a corrupt row batch')
      }
    }
    this.#position = p
    this.#pending = row
    this.#pendingNumber = number
    this.#pendingProps = props
    this.#pendingHeight = height
  }

  #text(buffer: Uint8Array, start: number, length: number): string {
    if (length <= ASCII_FAST_PATH_LENGTH) {
      let text = ''
      for (let i = start, end = start + length; i < end; i++) {
        const code = buffer[i]!
        if (code > 127) return this.#decodeUtf8(buffer, start, start + length)
        text += String.fromCharCode(code)
      }
      return text
    }
    return this.#decodeUtf8(buffer, start, start + length)
  }
}

function headerName(value: ReadValue, column: number): string {
  if (value === null || value === '') return `column_${column}`
  return value instanceof Date ? value.toISOString() : String(value)
}

/**
 * Builds records from rows. Empty header cells are named `column_<n>`, repeated names get `_2`,
 * `_3`, … and cells beyond the header get `column_<n>` keys. Rows without values are skipped.
 */
class RecordBuilder {
  #names: string[] | undefined
  #number = 0

  constructor(private readonly headerRow: number) {
    if (!Number.isInteger(headerRow) || headerRow < 1) throw new XlsxError('headerRow is a 1-based row number')
  }

  push(row: ReadValue[]): ReadRecord | undefined {
    if (++this.#number < this.headerRow) return undefined
    const names = this.#names
    if (names === undefined) {
      this.#names = this.#header(row)
      return undefined
    }
    if (row.length === 0) return undefined
    if (row.length > names.length) this.#extend(names, row.length)
    const record: ReadRecord = {}
    for (let i = 0; i < names.length; i++) {
      const name = names[i]!
      const value = row[i] ?? null
      if (name === '__proto__') Object.defineProperty(record, name, { value, enumerable: true, writable: true, configurable: true })
      else record[name] = value
    }
    return record
  }

  #header(row: ReadValue[]): string[] {
    const names: string[] = []
    const taken = new Set<string>()
    const suffixes = new Map<string, number>()
    row.forEach((value, i) => {
      const base = headerName(value, i + 1)
      let name = base
      if (taken.has(name)) {
        let suffix = suffixes.get(base) ?? 1
        do name = `${base}_${++suffix}`
        while (taken.has(name))
        suffixes.set(base, suffix)
      }
      taken.add(name)
      names.push(name)
    })
    return names
  }

  #extend(names: string[], width: number): void {
    const taken = new Set(names)
    for (let i = names.length + 1; i <= width; i++) {
      let name = `column_${i}`
      while (taken.has(name)) name += '_'
      taken.add(name)
      names.push(name)
    }
  }
}

/** A sheet's rows as records keyed by the header row. Iterate it synchronously or with `for await`. */
export class SheetRecords implements IterableIterator<ReadRecord>, AsyncIterable<ReadRecord> {
  /** Same as `close()`, for `using`. Present where the runtime defines `Symbol.dispose`. */
  declare [Symbol.dispose]: () => void
  readonly #rows: SheetRows
  readonly #builder: RecordBuilder

  /** @internal */
  constructor(rows: SheetRows, headerRow: number) {
    this.#builder = new RecordBuilder(headerRow)
    this.#rows = rows
  }

  [Symbol.iterator](): this {
    return this
  }

  [Symbol.asyncIterator](): AsyncIterator<ReadRecord> {
    return {
      next: () => this.nextAsync(),
      return: async () => this.return(),
    }
  }

  next(): IteratorResult<ReadRecord, undefined> {
    for (let next = this.#rows.next(); !next.done; next = this.#rows.next()) {
      const record = this.#builder.push(next.value)
      if (record !== undefined) return { done: false, value: record }
    }
    return { done: true, value: undefined }
  }

  async nextAsync(): Promise<IteratorResult<ReadRecord, undefined>> {
    for (let next = await this.#rows.nextAsync(); !next.done; next = await this.#rows.nextAsync()) {
      const record = this.#builder.push(next.value)
      if (record !== undefined) return { done: false, value: record }
    }
    return { done: true, value: undefined }
  }

  return(): IteratorResult<ReadRecord, undefined> {
    this.#rows.close()
    return { done: true, value: undefined }
  }

  /** Stops reading and releases the sheet. */
  close(): void {
    this.#rows.close()
  }

  /** Reads the remaining records into an array. */
  toArray(): ReadRecord[] {
    return Array.from(this)
  }
}

const VISIBILITY = new Set(['visible', 'hidden', 'veryHidden'])
const KINDS = new Set(['worksheet', 'chartsheet', 'other'])

/**
 * An open XLSX workbook. Obtain one from `openWorkbook` or `openWorkbookSync`, read sheets with
 * {@link rows} or {@link records}, and {@link close} it when done (or use `using`).
 */
export class Workbook {
  /** Same as `close()`, for `using`. Present where the runtime defines `Symbol.dispose`. */
  declare [Symbol.dispose]: () => void
  /** The sheets in workbook order, including hidden sheets and chart sheets. */
  readonly sheets: readonly SheetInfo[]
  /** True if the workbook uses the 1904 date system. Dates are converted either way. */
  readonly date1904: boolean
  #engine: EngineWorkbook | undefined
  readonly #utc: boolean

  /** @internal */
  constructor(engine: EngineWorkbook, options: ReadOptions = {}) {
    this.#engine = engine
    this.#utc = options.dates === 'utc'
    this.sheets = Object.freeze(
      guard(() => engine.sheets()).map((s) =>
        Object.freeze({
          name: s.name,
          visible: (VISIBILITY.has(s.visible) ? s.visible : 'visible') as SheetInfo['visible'],
          kind: (KINDS.has(s.kind) ? s.kind : 'other') as SheetInfo['kind'],
        }),
      ),
    )
    this.date1904 = guard(() => engine.date1904)
  }

  /** The sheet names in workbook order. */
  get sheetNames(): string[] {
    return this.sheets.map((s) => s.name)
  }

  /**
   * The rows of a sheet (default: the first). See {@link SheetRows}. Several sheets, or the same
   * sheet twice, can be read at the same time.
   */
  rows(sheet: SheetRef, options: RowsWithPropertiesOptions): SheetRows<ReadRow>
  rows(sheet?: SheetRef, options?: RowsOptions): SheetRows
  rows(sheet: SheetRef = 0, options: RowsOptions = {}): SheetRows<ReadValue[]> | SheetRows<ReadRow> {
    const engine = this.#open()
    const index = this.#index(sheet)
    if (this.sheets[index]!.kind === 'chartsheet') {
      throw new XlsxError(`${JSON.stringify(this.sheets[index]!.name)} is a chart sheet and has no cells`)
    }
    return new SheetRows<ReadValue[]>(
      guard(() => engine.rows(index)),
      this.#utc,
      options.skipEmpty ?? false,
      options.withProperties ?? false,
    ) as SheetRows<ReadValue[]> | SheetRows<ReadRow>
  }

  /**
   * The Excel tables of a sheet (default: the first), from top to bottom, then left to right.
   * Tables are stored apart from the rows and are read on each call; reading rows does not load
   * them.
   */
  tables(sheet: SheetRef = 0): ReadTable[] {
    const engine = this.#open()
    const index = this.#index(sheet)
    return guard(() => engine.tables(index)).map((t) =>
      Object.freeze({
        firstRow: t.firstRow,
        firstColumn: t.firstColumn,
        lastRow: t.lastRow,
        lastColumn: t.lastColumn,
        options: Object.freeze({
          name: t.name,
          columns: Object.freeze([...t.columns]),
          style: t.style,
          headerRow: t.headerRow,
          autofilter: t.autofilter,
          rowStripes: t.rowStripes,
          columnStripes: t.columnStripes,
          firstColumn: t.highlightFirstColumn,
          lastColumn: t.highlightLastColumn,
          totalsRow: t.totalsRow,
        }),
      }),
    )
  }

  /**
   * The workbook's document properties. Fields the file does not set are left out; `custom` is
   * always present, in file order. Custom values of other types (vectors, blobs) are left out, and
   * integer types read as numbers. The property parts are read on each call.
   */
  properties(): DocumentProperties {
    const engine = this.#open()
    const p = guard(() => engine.properties())
    const out: { -readonly [K in keyof DocumentProperties]: DocumentProperties[K] } = {}
    for (const key of PROPERTY_TEXT_KEYS) {
      const value = p[key]
      if (typeof value === 'string') out[key] = value
    }
    if (typeof p.created === 'number') out.created = new Date(p.created)
    if (typeof p.modified === 'number') out.modified = new Date(p.modified)
    const custom: Record<string, CustomPropertyValue> = {}
    for (const c of p.custom) {
      if (c.kind === 'text') custom[c.name] = c.text ?? ''
      else if (c.kind === 'number') custom[c.name] = c.number ?? 0
      else if (c.kind === 'boolean') custom[c.name] = c.boolean ?? false
      else if (c.kind === 'date') custom[c.name] = new Date(c.number ?? 0)
    }
    out.custom = Object.freeze(custom)
    return Object.freeze(out)
  }

  /**
   * The merged ranges of a sheet (default: the first), from top to bottom, then left to right. The
   * file stores them after the rows, so each call reads the sheet once more and skips the cell data
   * without parsing it; reading rows does not look at them. A range stored reversed (`C5:A1`) is
   * returned as `A1:C5`, and a range of a single cell is left out. A reference that cannot be
   * parsed or lies outside the sheet throws an {@link XlsxError}. A chart sheet has none.
   */
  mergedRanges(sheet: SheetRef = 0): MergedRange[] {
    const engine = this.#open()
    const index = this.#index(sheet)
    const flat = guard(() => engine.mergedRanges(index))
    const ranges: MergedRange[] = new Array(flat.length / 4)
    for (let i = 0, j = 0; j < flat.length; i++, j += 4) {
      ranges[i] = Object.freeze({ firstRow: flat[j]!, firstColumn: flat[j + 1]!, lastRow: flat[j + 2]!, lastColumn: flat[j + 3]! })
    }
    return ranges
  }

  /**
   * The rows below the header row as records keyed by its texts. Empty header cells are named
   * `column_<n>`, repeated names get `_2`, `_3`, …, and rows without values are skipped.
   */
  records(sheet: SheetRef = 0, options: RecordsOptions = {}): SheetRecords {
    const headerRow = options.headerRow ?? 1
    return new SheetRecords(this.rows(sheet), headerRow)
  }

  /** Releases the workbook. Rows already obtained can still be read. */
  close(): void {
    const engine = this.#engine
    this.#engine = undefined
    engine?.close()
  }

  #open(): EngineWorkbook {
    if (this.#engine === undefined) throw new XlsxError('the workbook is closed')
    return this.#engine
  }

  #index(sheet: SheetRef): number {
    const sheets = this.sheets
    const count = sheets.length
    let index: number
    if (typeof sheet === 'number') {
      if (!Number.isInteger(sheet)) throw new XlsxError(`sheet index must be an integer, not ${sheet}`)
      index = sheet < 0 ? sheet + count : sheet
      if (index < 0 || index >= count) throw new XlsxError(`no worksheet at index ${sheet}; the workbook has ${count}`)
    } else if (typeof sheet === 'string') {
      index = sheets.findIndex((s) => s.name === sheet)
      if (index < 0) {
        const lower = sheet.toLowerCase()
        index = sheets.findIndex((s) => s.name.toLowerCase() === lower)
      }
      if (index < 0) throw new XlsxError(`no worksheet ${JSON.stringify(sheet)}; the workbook has ${JSON.stringify(this.sheetNames)}`)
    } else {
      throw new XlsxError('sheet must be a name or a 0-based index')
    }
    return index
  }
}

// Installed only where the runtime has Symbol.dispose; the classes declare the member for TypeScript.
const dispose = (Symbol as { dispose?: symbol }).dispose
if (dispose !== undefined) {
  for (const type of [Workbook, SheetRows, SheetRecords]) {
    Object.defineProperty(type.prototype, dispose, {
      value(this: { close(): void }) {
        this.close()
      },
      configurable: true,
      writable: true,
    })
  }
}

/** Bytes of a workbook, or something that yields them. */
export type BytesSource =
  | Uint8Array
  | ArrayBuffer
  | ArrayBufferView
  | { arrayBuffer(): Promise<ArrayBuffer> }
  | ReadableStream<Uint8Array>
  | AsyncIterable<Uint8Array>

/** @internal Views `source` as bytes without copying, or returns undefined. */
export function bytesOf(source: unknown): Uint8Array | undefined {
  if (source instanceof Uint8Array) return source
  if (source instanceof ArrayBuffer) return new Uint8Array(source)
  if (ArrayBuffer.isView(source)) return new Uint8Array(source.buffer, source.byteOffset, source.byteLength)
  return undefined
}

function concat(parts: readonly Uint8Array[], length: number): Uint8Array {
  if (parts.length === 1) return parts[0]!
  const out = new Uint8Array(length)
  let offset = 0
  for (const part of parts) {
    out.set(part, offset)
    offset += part.length
  }
  return out
}

/** @internal Reads a {@link BytesSource} into memory. */
export async function collectBytes(source: BytesSource): Promise<Uint8Array> {
  const bytes = bytesOf(source)
  if (bytes !== undefined) return bytes
  if (typeof (source as { arrayBuffer?: unknown }).arrayBuffer === 'function') {
    return new Uint8Array(await (source as { arrayBuffer(): Promise<ArrayBuffer> }).arrayBuffer())
  }
  const parts: Uint8Array[] = []
  let length = 0
  const add = (chunk: unknown): void => {
    const part = bytesOf(chunk)
    if (part === undefined) throw new XlsxError(`a workbook stream must yield bytes, not ${typeof chunk}`)
    parts.push(part)
    length += part.length
  }
  if (typeof (source as ReadableStream<Uint8Array>).getReader === 'function') {
    const reader = (source as ReadableStream<Uint8Array>).getReader()
    try {
      for (let next = await reader.read(); !next.done; next = await reader.read()) add(next.value)
    } finally {
      reader.releaseLock()
    }
    return concat(parts, length)
  }
  if (typeof (source as AsyncIterable<Uint8Array>)[Symbol.asyncIterator] === 'function') {
    for await (const chunk of source as AsyncIterable<Uint8Array>) add(chunk)
    return concat(parts, length)
  }
  throw new XlsxError('the workbook source must be bytes, a Blob, a stream or an async iterable of bytes')
}

/** @internal The reader options the engines take. */
export function engineOptions(options: ReadOptions): EngineReadOptions {
  return {
    maxSharedStringsBytes: options.maxSharedStringsBytes,
    includeEmptyRows: options.includeEmptyRows,
    maxTables: options.maxTables,
    maxTableBytes: options.maxTableBytes,
    maxMergedRanges: options.maxMergedRanges,
    maxTokenBytes: options.maxTokenBytes,
    maxRowTextBytes: options.maxRowTextBytes,
  }
}

/** @internal Opens a workbook held in memory on the current engine. */
export function openBytes(bytes: Uint8Array, options: ReadOptions): Workbook {
  const engine = currentEngine()
  const native = guard(() =>
    engine.openWorkbook(bytes, engineOptions(options)),
  )
  return new Workbook(native, options)
}

/** @internal Yields the rows of one sheet and closes the workbook. */
export async function* iterRowsOf<T = ReadValue[]>(
  workbook: Workbook,
  sheet: SheetRef,
  options: RowsOptions,
): AsyncGenerator<T, void, undefined> {
  try {
    const rows = workbook.rows(sheet, options) as unknown as SheetRows<T>
    try {
      yield* rows
    } finally {
      rows.close()
    }
  } finally {
    workbook.close()
  }
}

/** @internal Yields the records of one sheet and closes the workbook. */
export async function* iterRecordsOf(
  workbook: Workbook,
  sheet: SheetRef,
  options: RecordsOptions,
): AsyncGenerator<ReadRecord, void, undefined> {
  try {
    const records = workbook.records(sheet, options)
    try {
      yield* records
    } finally {
      records.close()
    }
  } finally {
    workbook.close()
  }
}
