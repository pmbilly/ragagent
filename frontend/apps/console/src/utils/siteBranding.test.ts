import assert from 'node:assert/strict'
import test from 'node:test'

import { applyDocumentBranding } from './siteBranding.ts'

class FakeElement {
  attrs = new Map<string, string>()

  setAttribute(name: string, value: string) {
    this.attrs.set(name, value)
  }

  getAttribute(name: string) {
    return this.attrs.get(name) ?? null
  }
}

function fakeDocument(initial: FakeElement[] = []) {
  const nodes = [...initial]
  const doc = {
    title: 'RagAgent Platform',
    head: {
      appendChild(element: FakeElement) {
        nodes.push(element)
      },
    },
    createElement: () => new FakeElement(),
    querySelector(selector: string) {
      const rel = selector.match(/^link\[rel="(.+)"\]$/)?.[1]
      const name = selector.match(/^meta\[name="(.+)"\]$/)?.[1]
      return (
        nodes.find((node) =>
          rel ? node.getAttribute('rel') === rel : node.getAttribute('name') === name,
        ) ?? null
      )
    },
  }
  return { doc, nodes }
}

const branding = (overrides: Partial<Record<'title' | 'description' | 'logo' | 'icon', string>> = {}) => ({
  title: '',
  description: '',
  logo: '',
  icon: '',
  ...overrides,
})

test('blank branding leaves the document head untouched', () => {
  const { doc, nodes } = fakeDocument()
  applyDocumentBranding(branding(), doc as unknown as Document)
  assert.equal(doc.title, 'RagAgent Platform')
  assert.equal(nodes.length, 0)
})

test('configured title and description overwrite the head', () => {
  const { doc, nodes } = fakeDocument()
  applyDocumentBranding(
    branding({ title: 'Acme Console', description: 'Acme knowledge base' }),
    doc as unknown as Document,
  )
  assert.equal(doc.title, 'Acme Console')
  const meta = nodes.find((node) => node.getAttribute('name') === 'description')
  assert.equal(meta?.getAttribute('content'), 'Acme knowledge base')
})

test('configured icon rewrites every icon link and keeps a single copy', () => {
  const icon = new FakeElement()
  icon.setAttribute('rel', 'shortcut icon')
  icon.setAttribute('href', './public/favicon.ico')
  const { doc, nodes } = fakeDocument([icon])

  applyDocumentBranding(branding({ icon: 'data:image/png;base64,AAA' }), doc as unknown as Document)
  assert.equal(icon.getAttribute('href'), 'data:image/png;base64,AAA')
  assert.equal(nodes.filter((node) => node.getAttribute('rel') === 'shortcut icon').length, 1)

  applyDocumentBranding(branding({ icon: 'data:image/png;base64,BBB' }), doc as unknown as Document)
  assert.equal(nodes.filter((node) => node.getAttribute('rel') === 'shortcut icon').length, 1)
})
