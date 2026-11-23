<script setup lang="ts">
import { ImageViewer } from 'tdesign-vue-next'

defineProps(['reviewImg', 'reviewUrl'])
const emit = defineEmits(['closePreImg'])

const close = () => {
  emit('closePreImg')
}
</script>

<template>
  <ImageViewer
    :visible="reviewImg"
    closeOnOverlay
    closeOnEscKeydown
    :images="reviewUrl ? [reviewUrl] : []"
    @close="close"
  />
</template>
