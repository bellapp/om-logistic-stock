import { Fragment, type ReactNode } from "react"

/**
 * Rendu markdown minimal et SÛR (aucun HTML injecté) pour les réponses de l'assistant :
 * paragraphes, listes à puces / numérotées, **gras**, `code`, tableaux simples.
 */

function inline(text: string): ReactNode[] {
  const parts: ReactNode[] = []
  const re = /(\*\*[^*]+\*\*|`[^`]+`)/g
  let last = 0
  let m: RegExpExecArray | null
  let i = 0
  while ((m = re.exec(text)) !== null) {
    if (m.index > last) parts.push(text.slice(last, m.index))
    const tok = m[0]
    if (tok.startsWith("**")) {
      parts.push(<strong key={i++} className="font-semibold">{tok.slice(2, -2)}</strong>)
    } else {
      parts.push(
        <code key={i++} className="rounded bg-black/10 px-1 py-0.5 text-[0.85em]">{tok.slice(1, -1)}</code>
      )
    }
    last = m.index + tok.length
  }
  if (last < text.length) parts.push(text.slice(last))
  return parts
}

const isBullet = (l: string) => /^\s*[-*•]\s+/.test(l)
const isNumbered = (l: string) => /^\s*\d+[.)]\s+/.test(l)
const isTableRow = (l: string) => /^\s*\|.*\|\s*$/.test(l)
const isTableSep = (l: string) => /^\s*\|[\s:|-]+\|\s*$/.test(l)
const cells = (l: string) => l.trim().replace(/^\|/, "").replace(/\|$/, "").split("|").map((c) => c.trim())

export function MarkdownLite({ text }: { text: string }) {
  const lines = text.replace(/\r/g, "").split("\n")
  const blocks: ReactNode[] = []
  let i = 0
  let key = 0

  while (i < lines.length) {
    const line = lines[i]

    if (!line.trim()) { i++; continue }

    if (isTableRow(line)) {
      const rows: string[][] = []
      while (i < lines.length && isTableRow(lines[i])) {
        if (!isTableSep(lines[i])) rows.push(cells(lines[i]))
        i++
      }
      const [head, ...body] = rows
      blocks.push(
        <div key={key++} className="my-2 overflow-x-auto">
          <table className="w-full border-collapse text-xs">
            <thead>
              <tr>{head.map((c, j) => (
                <th key={j} className="border-b border-gray-300 px-2 py-1 text-left font-semibold">{inline(c)}</th>
              ))}</tr>
            </thead>
            <tbody>
              {body.map((r, ri) => (
                <tr key={ri} className="odd:bg-black/[0.03]">
                  {r.map((c, j) => <td key={j} className="px-2 py-1 align-top">{inline(c)}</td>)}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )
      continue
    }

    if (isBullet(line) || isNumbered(line)) {
      const ordered = isNumbered(line)
      const items: string[] = []
      while (i < lines.length && (ordered ? isNumbered(lines[i]) : isBullet(lines[i]))) {
        items.push(lines[i].replace(ordered ? /^\s*\d+[.)]\s+/ : /^\s*[-*•]\s+/, ""))
        i++
      }
      const Tag = ordered ? "ol" : "ul"
      blocks.push(
        <Tag key={key++} className={`my-1.5 space-y-0.5 pl-5 ${ordered ? "list-decimal" : "list-disc"}`}>
          {items.map((it, j) => <li key={j}>{inline(it)}</li>)}
        </Tag>
      )
      continue
    }

    // Paragraphe : on regroupe les lignes consécutives
    const para: string[] = []
    while (
      i < lines.length && lines[i].trim() &&
      !isBullet(lines[i]) && !isNumbered(lines[i]) && !isTableRow(lines[i])
    ) {
      para.push(lines[i])
      i++
    }
    blocks.push(
      <p key={key++} className="my-1.5 first:mt-0 last:mb-0">
        {para.map((p, j) => (
          <Fragment key={j}>{j > 0 && <br />}{inline(p)}</Fragment>
        ))}
      </p>
    )
  }

  return <div className="text-sm leading-relaxed break-words">{blocks}</div>
}
