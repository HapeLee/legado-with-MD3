import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'

const source = readFileSync(new URL('../src/utils/pageTurn.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { target: ts.ScriptTarget.ES2021, module: ts.ModuleKind.ESNext },
})
const { getPageTurnTarget } = await import(
  'data:text/javascript;base64,' + Buffer.from(outputText).toString('base64')
)

test('consecutive page turns accumulate their targets with 100 px overlap', () => {
  const first = getPageTurnTarget(120, 768, 4000)
  assert.deepEqual(first, { target: 788, waitingAt: 788 })
  assert.deepEqual(getPageTurnTarget(first.target, 768, 4000), {
    target: 1456,
    waitingAt: 1456,
  })
})

test('a turn retains its full target when the loaded content ends early', () => {
  assert.deepEqual(getPageTurnTarget(820, 768, 1000), {
    target: 1488,
    waitingAt: 1000,
  })
})

test('a viewport smaller than the overlap still moves forward', () => {
  assert.deepEqual(getPageTurnTarget(820, 90, 1000), {
    target: 821,
    waitingAt: 821,
  })
})
