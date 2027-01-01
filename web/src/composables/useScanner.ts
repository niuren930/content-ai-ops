import { computed, inject, ref, type InjectionKey, type Ref } from 'vue'

/** 实例能力标签只解释部署配置，文件使用资格仍由服务端逐份判定。 */
export interface ScanConfig {
  /** 只表示辅助整理和问答选段的配置，不表示服务当前可用。 */
  metadataMode?: 'OFF' | 'RULES' | 'MODEL'
  /** 仅表示已配置语义检索，不代表索引已经可用。 */
  embeddingEnabled?: boolean
  /** signature 仅识别测试签名。 */
  scanner: 'signature' | 'clamav'
  /** 调度关闭后新上传文件可能长期待扫描。 */
  processingEnabled: boolean
}

/** 应用共享一次能力查询，避免为每一份文件单独读取。 */
export const scanConfigKey: InjectionKey<Ref<ScanConfig | null>> = Symbol('scanConfig')

/** 未能读取实例配置时避免对扫描能力作出承诺。 */
export function useScanner() {
  const config = inject(scanConfigKey, ref(null))
  const mode = computed(() => config.value?.scanner)
  const description = computed(() => {
    const engine = mode.value === 'signature' ? '开发模式仅检查 EICAR 测试签名，无法替代病毒扫描。'
      : mode.value === 'clamav' ? '文件扫描使用 ClamAV。' : '扫描引擎信息暂不可用。'
    return config.value?.processingEnabled === false ? engine + '后台扫描调度已关闭。' : engine
  })
  const cleanLabel = computed(() => mode.value === 'signature' ? '仅完成开发测试检查'
    : mode.value === 'clamav' ? 'ClamAV 扫描通过' : '扫描通过（引擎未确认）')
  return { description, cleanLabel }
}
