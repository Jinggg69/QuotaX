// 调用记录优先按供应商识别，只有模型名时匹配完整的 DeepSeek 前缀。
export function isDeepSeekModel(name: string, provider?: string) {
  return provider ? provider.toLowerCase() === 'deepseek' : /^deepseek(?:$|[-_. /])/i.test(name)
}
