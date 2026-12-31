/** 只按已鉴权下载的响应类型匹配预览器，文件名不参与格式判断。 */
export function remotePreview(blob: Blob, fileId: string) {
  const extensions: Record<string, string> = {
    'image/png': 'png', 'image/jpeg': 'jpg', 'image/webp': 'webp', 'image/gif': 'gif',
    'application/pdf': 'pdf', 'text/plain': 'txt', 'text/markdown': 'md', 'text/csv': 'csv',
    'audio/mpeg': 'mp3', 'video/mp4': 'mp4', 'video/webm': 'webm', 'audio/wav': 'wav',
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document': 'docx',
    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': 'xlsx',
    'application/vnd.openxmlformats-officedocument.presentationml.presentation': 'pptx',
  }
  const extension = extensions[blob.type.split(';')[0]!.trim().toLowerCase()]
  return new File([blob], extension ? `${fileId}.${extension}` : fileId, { type: blob.type })
}
