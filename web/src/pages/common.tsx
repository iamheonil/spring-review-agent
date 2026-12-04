import ReactMarkdown from 'react-markdown'
import remarkGfm from 'remark-gfm'
import { STATUS_LABEL } from '../api'

export function StatusBadge({ status }: { status: string }) {
  return <span className={`badge ${status}`}>{STATUS_LABEL[status] ?? status}</span>
}

export function Markdown({ text }: { text: string }) {
  // PR 코멘트용 HTML 주석(<!-- spring-review-agent -->)은 빼고 보여 준다
  return <div className="markdown"><ReactMarkdown remarkPlugins={[remarkGfm]}>{text.replace(/<!--[\s\S]*?-->/g, '')}</ReactMarkdown></div>
}
