<script setup lang="ts">
import type { Asset } from '../types/api'
import { publicationOf, publicationLabels } from '../composables/useAssetCatalog'

/** 目录、网格与详情共用同一发布标识。 */
defineProps<{ asset: Asset }>()
</script>

<template>
  <span class="status-tag" :class="{ danger: asset.status === 'WITHDRAWN', pending: publicationOf(asset) === 'PENDING' }">
    {{ publicationLabels[publicationOf(asset)] }}
  </span>
</template>
