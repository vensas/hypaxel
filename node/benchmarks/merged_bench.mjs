// Benchmark for reading merged ranges, against SheetJS's `!merges`.
//
// The file holds the read benchmark's 10 columns with inline strings, and the first two cells of
// every tenth row merged: rows / 10 merged ranges stored after the cell data, like the Rust and
// Python merged-range benchmarks. Each case runs in its own process, so peak RSS is per case; the
// best of --runs runs is reported. Every case prints the number of ranges (or non-empty cells) it
// read and a checksum over the 1-based bounds, so the readers can be checked against each other.
//
//   node benchmarks/merged_bench.mjs                  # 1,000,000 rows, 3 runs
//   node benchmarks/merged_bench.mjs 100000 --runs 5

import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises'
import { loadavg, tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

import * as XLSX from 'xlsx'

import { Writer, openWorkbookSync } from '../lib/index.js'
import * as wasm from '../lib/browser/browser.js'

// Peak resident memory of this process in KiB. On Linux maxRSS also counts the memory of the
// parent process this one was started from, up to the exec; VmHWM covers this process only.
function peakRss() {
  if (process.platform === 'linux') {
    const match = readFileSync('/proc/self/status', 'utf8').match(/^VmHWM:\s+(\d+) kB/m)
    if (match) return Number(match[1])
  }
  return process.resourceUsage().maxRSS
}

const CATEGORIES = ['Hardware', 'Software', 'Services', 'Consulting', 'Support', 'Training']
const HEADER = ['id', 'name', 'category', 'price', 'amount', 'created', 'active', 'quantity', 'comment', 'ratio']
const START = Date.UTC(2024, 0, 1)

async function generate(path, count) {
  const writer = new Writer({ dates: 'utc' })
  const sheet = writer.addWorksheet('Data')
  sheet.writeRow(HEADER)
  for (let i = 0; i < count; i++) {
    sheet.writeRow([
      i,
      `Customer ${i % 5000}`,
      CATEGORIES[i % CATEGORIES.length],
      i * 1.25,
      i * 0.01,
      new Date(START + i * 60_000),
      i % 2 === 0,
      i * 3,
      `Unique comment #${i}`,
      i / 7,
    ])
    if (i % 10 === 0) sheet.mergeCells(i + 1, 0, i + 1, 1)
  }
  await writeFile(path, writer.finish())
}

function checksum(ranges) {
  let total = 0
  // Sums Excel's 1-based numbers, as recorded: mergedRanges is 0-based, SheetJS is converted below.
  for (const r of ranges) total += r.firstRow + r.firstColumn + r.lastRow + r.lastColumn + 4
  return { count: ranges.length, total }
}

const CASES = {
  'hypaxel mergedRanges': async (path) => checksum(openWorkbookSync(path).mergedRanges(0)),
  'hypaxel (WebAssembly) mergedRanges': async (path) => {
    wasm.initSync(await readFile(new URL('../lib/browser/wasm/hypaxel_bg.wasm', import.meta.url)))
    return checksum(wasm.openWorkbookSync(await readFile(path)).mergedRanges(0))
  },
  'hypaxel rows, every row': async (path) => {
    let count = 0
    for (const row of openWorkbookSync(path).rows()) for (const value of row) if (value !== null) count++
    return { count, total: 0 }
  },
  'SheetJS read, !merges': async (path) => {
    XLSX.set_fs(await import('node:fs'))
    const book = XLSX.readFile(path, { dense: true })
    const merges = book.Sheets[book.SheetNames[0]]['!merges'] ?? []
    return checksum(merges.map(({ s, e }) => ({ firstRow: s.r, firstColumn: s.c, lastRow: e.r, lastColumn: e.c })))
  },
}

if (process.argv[2] === '--case') {
  const [name, path] = [process.argv[3], process.argv[4]]
  const started = performance.now()
  const { count, total } = await CASES[name](path)
  const ms = performance.now() - started
  console.log(JSON.stringify({ ms, count, total, rss: peakRss() }))
} else {
  const args = process.argv.slice(2)
  let runs = 3
  const at = args.indexOf('--runs')
  if (at >= 0) runs = Number(args.splice(at, 2)[1])
  const count = Number(args[0] ?? 1_000_000)
  if (!Number.isSafeInteger(count) || count < 0 || !Number.isSafeInteger(runs) || runs < 1) {
    throw new Error('usage: node benchmarks/merged_bench.mjs [rows] [--runs N]')
  }
  const directory = await mkdtemp(join(tmpdir(), 'hypaxel-merged-bench-'))
  try {
    const path = join(directory, 'merged.xlsx')
    await generate(path, count)
    const size = (await stat(path)).size
    const xlsxVersion = JSON.parse(await readFile(new URL('../node_modules/xlsx/package.json', import.meta.url), 'utf8')).version
    console.log(
      `${count.toLocaleString('en-US')} rows x 10 columns, ${Math.ceil(count / 10).toLocaleString('en-US')} merged ranges, ` +
        `${(size / 1024 / 1024).toFixed(1)} MB, inline strings, Node ${process.version}, ${process.platform} ${process.arch}, SheetJS ${xlsxVersion}`,
    )
    console.log(`load average before: ${loadavg().map((x) => x.toFixed(1)).join(' ')}`)
    for (const name of Object.keys(CASES)) {
      let best
      for (let run = 0; run < runs; run++) {
        // SheetJS holds the whole sheet in the JavaScript heap.
        const flags = name.startsWith('SheetJS') ? ['--max-old-space-size=16384'] : []
        let result
        try {
          const output = execFileSync(process.execPath, [...flags, fileURLToPath(import.meta.url), '--case', name, path], {
            encoding: 'utf8',
            stdio: ['ignore', 'pipe', 'pipe'],
          })
          result = JSON.parse(output)
        } catch (e) {
          console.log(`${name.padEnd(36)} failed: ${String(e.stderr ?? e.message).trim().split('\n').at(-1)}`)
          break
        }
        if (best === undefined || result.ms < best.ms) best = result
      }
      if (best === undefined) continue
      const megabytes = ((best.rss * 1024) / 1024 / 1024).toFixed(0).padStart(6)
      console.log(
        `${name.padEnd(36)} ${(best.ms / 1000).toFixed(2).padStart(8)} s  ${megabytes} MB peak RSS  ` +
          `${best.count.toLocaleString('en-US').padStart(12)}  ${best.total.toLocaleString('en-US').padStart(16)}`,
      )
    }
    console.log(`load average after: ${loadavg().map((x) => x.toFixed(1)).join(' ')}`)
  } finally {
    await rm(directory, { recursive: true, force: true })
  }
}
