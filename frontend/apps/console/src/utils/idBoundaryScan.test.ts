import assert from 'node:assert/strict'
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'
import test from 'node:test'

const FRONTEND_ROOT = join(import.meta.dirname, '..', '..', '..', '..')

/**
 * Object IDs are decimal strings end-to-end. Number()/parseInt()/parseFloat()
 * on an ID expression silently rounds values above 2^53, so this scan keeps
 * those conversions out of the console/widget/chat-kit sources.
 *
 * Allowlisted (legitimate numeric fields):
 *   - tagId / seqId: display sequences, not object PKs
 *   - counts, sizes, durations, scores, indices, style values: handled by the
 *     identifier pattern (they do not end in Id).
 */
function collectSourceFiles(dir: string, out: string[] = []): string[] {
  let entries: string[]
  try {
    entries = readdirSync(dir)
  } catch {
    return out
  }
  for (const entry of entries) {
    if (entry === 'node_modules' || entry === 'dist' || entry === 'dist-widget') continue
    const full = join(dir, entry)
    const stat = statSync(full)
    if (stat.isDirectory()) {
      collectSourceFiles(full, out)
    } else if (/\.(ts|vue)$/.test(entry) && !entry.endsWith('.test.ts')) {
      out.push(full)
    }
  }
  return out
}

const SOURCE_ROOTS = [
  join(FRONTEND_ROOT, 'apps/console/src'),
  join(FRONTEND_ROOT, 'apps/widget/src'),
  join(FRONTEND_ROOT, 'packages/chat-kit/src'),
]

const NUMERIC_CONVERSION = /\b(?:Number|parseInt|parseFloat)\s*\(\s*([^)]*)\)/g
const ID_EXPRESSION = /\b(?:[A-Za-z_$][\w$]*Id|id|ids|Id)\b|\[['"]id['"]\]/
const NUMERIC_DISPLAY_SEQUENCE = /\b(?:tagId|seqId)\b/

function isCommentLine(line: string): boolean {
  const trimmed = line.trimStart()
  return trimmed.startsWith('//') || trimmed.startsWith('*') || trimmed.startsWith('/*')
}

test('object-id expressions are never coerced through Number/parseInt/parseFloat', () => {
  const violations: string[] = []
  for (const root of SOURCE_ROOTS) {
    for (const file of collectSourceFiles(root)) {
      const lines = readFileSync(file, 'utf8').split('\n')
      lines.forEach((line, index) => {
        if (isCommentLine(line)) return
        const code = line.split('//')[0]
        NUMERIC_CONVERSION.lastIndex = 0
        let match: RegExpExecArray | null
        while ((match = NUMERIC_CONVERSION.exec(code)) !== null) {
          const expression = match[1]
          if (!ID_EXPRESSION.test(expression)) continue
          if (NUMERIC_DISPLAY_SEQUENCE.test(expression)) continue
          violations.push(`${relative(FRONTEND_ROOT, file)}:${index + 1}: ${match[0]}`)
        }
      })
    }
  }
  assert.deepEqual(violations, [], `ID 表达式不允许 Number()/parseInt()/parseFloat():\n${violations.join('\n')}`)
})