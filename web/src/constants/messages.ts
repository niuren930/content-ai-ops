/** 前端用户提示与异常兜底文案。 */
export const ERROR_MESSAGES = {
  operationFailed: '操作失败',
  registerSuccess: '注册成功，请登录。',
  registerFailed: '注册失败',
  loginFailed: '登录失败',
  createWorkspaceFailed: '创建工作空间失败',
  createAssetFailed: '创建资产失败',
  loadAssetFilesFailed: '加载资产文件失败',
  uploadAssetFileFailed: '上传文件失败',
  downloadAssetFileFailed: '下载文件失败',
  loadWorkspaceFailed: '加载工作空间失败',
  requestFailed: (status: number) => `请求失败（${status}）`,
} as const
