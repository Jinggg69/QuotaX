export type CsvValue = string | number | null | undefined

// 保留精确的负数差额，转义公式前缀、分隔符和引号，缺失字段留空。
function csvField(value: CsvValue) {
  const raw = String(value ?? '')
  const numeric = /^-\d+(?:\.\d+)?$/.test(raw)
  const formula = /^[\s\u0000-\u001f]*[=+\-@＝＋－＠]/.test(raw) || /^[\r\n\t]/.test(raw)
  const safe = !numeric && formula ? "'" + raw : raw
  return '"' + safe.replaceAll('"', '""') + '"'
}

// 导出带 UTF-8 标记的表格，每条记录使用 CRLF 结尾。
export function csvDocument(rows: CsvValue[][]) {
  return '\uFEFF' + rows.map(row => row.map(csvField).join(',')).join('\r\n') + '\r\n'
}

// 在浏览器本地下载当前快照，触发下载后释放临时链接。
export function downloadCsv(filename: string, data: string) {
  const url = URL.createObjectURL(new Blob([data], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  link.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
