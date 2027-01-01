<script setup lang="ts">
/** 统一 24 像素线框图标。图标仅作提示，可访问名称由外层文字或按钮提供。 */
const paths = {
  ask: 'M5 4h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H9l-5 3v-3a2 2 0 0 1-1-2V6a2 2 0 0 1 2-2ZM10 9a2 2 0 1 1 3 1.7q-1 .6-1 1.3m0 3h.01',
  inbox: 'M5 10a7 7 0 0 1 14 0v4l2 3H3l2-3v-4M10 20a2.5 2.5 0 0 0 4 0',
  close: 'M6 6l12 12M18 6 6 18',
  left: 'm15 5-7 7 7 7',
  right: 'm9 5 7 7-7 7',
  minus: 'M5 12h14',
  fit: 'M4 9V4h5m6 0h5v5m0 6v5h-5M9 20H4v-5',
  rotate: 'M3 11a9 9 0 1 1 2.7 7M3 4v7h7',
  download: 'M12 3v12m-5-5 5 5 5-5M4 16v4h16v-4',
  star: 'm12 3 2.8 5.7 6.3.9-4.6 4.5 1.1 6.3L12 17.5l-5.6 2.9 1.1-6.3-4.6-4.5 6.3-.9Z',
  overview: 'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
  assets: 'M3 6a2 2 0 0 1 2-2h5l2 3h7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2ZM3 10h18',
  uploads: 'M12 16V3m-5 5 5-5 5 5M3 15v4a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-4',
  planning: 'M3 5h18v16H3zM3 10h18M7 3v4m10-4v4M7 15h3m4 0h2',
  'work-orders': 'M4 3h16a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1ZM8 8v7m4-7v3m4-3v9',
  distribution: 'M21 3 3 10l7 4 4 7 7-18ZM10 14 21 3',
  reports: 'M5 3h10l4 4v14H5zM14 3v5h5M8 17v-3m4 3v-7m4 7v-5',
  feedback: 'M4 4h16a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1H9l-6 4V5a1 1 0 0 1 1-1ZM7 9h10M7 13h6',
  members: 'M2 20v-2a5 5 0 0 1 5-5h4a5 5 0 0 1 5 5v2M9 3a3.5 3.5 0 1 0 .01 7A3.5 3.5 0 0 0 9 3ZM16 3a3.5 3.5 0 0 1 0 7m2 3a5 5 0 0 1 4 5v2',
  settings: 'M3 6h4m4 0h10M3 12h10m4 0h4M3 18h5m4 0h9M7 4h4v4H7zM13 10h4v4h-4zM8 16h4v4H8z',
  audit: 'M3 11a9 9 0 1 1 2 7M3 5v6h6m3-4v5l3 2',
  logout: 'M10 4H4v16h6m-1-8h12m-5-5 5 5-5 5',
  refresh: 'M20 10a8 8 0 0 0-14-4L3 9m0-5v5h5m-4 5a8 8 0 0 0 14 4l3-3m0 5v-5h-5',
  back: 'M20 12H4m6-6-6 6 6 6',
  list: 'M4 6h1m4 0h11M4 12h1m4 0h11M4 18h1m4 0h11',
  arrow: 'M4 12h16m-6-6 6 6-6 6',
  file: 'M5 2h9l5 5v15H5zM14 2v6h5M9 12h6m-6 4h4',
  search: 'M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0Zm-2 5.5 5 5',
  eye: 'M2 12Q12-4 22 12 12 28 2 12ZM15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z',
  hide: 'M3 3l18 18M9 5a10 10 0 0 1 13 7l-3 4M5 8l-3 4q6 9 13 6',
  share: 'M17 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6ZM6 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6Zm11 7a3 3 0 1 0 0-6 3 3 0 0 0 0 6ZM8.5 10.5l6-4m-6 7 6 4',
  edit: 'M4 15 16 3l5 5L9 20l-6 1zM13 6l5 5M3 21h18',
  plus: 'M5 12h14M12 5v14',
  filter: 'M3 7h4m4 0h10M3 17h10m4 0h4M7 5h4v4H7zm6 10h4v4h-4z',
}
/** 调用方只可选择已登记的图标，避免菜单出现空图。 */
defineProps<{ name: keyof typeof paths }>()
</script>

<template>
  <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true">
    <path :d="paths[name]" />
  </svg>
</template>
