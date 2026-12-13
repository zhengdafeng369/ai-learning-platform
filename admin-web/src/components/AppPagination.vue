<script setup lang="ts">
import { computed } from 'vue'

defineOptions({ inheritAttrs: false })

const props = withDefaults(defineProps<{
  total?: number
  pageSize?: number
  pageSizes?: number[]
  unit?: string
}>(), {
  total: 0,
  pageSize: 10,
  unit: '条',
})

const pageCount = computed(() => Math.max(1, Math.ceil(props.total / props.pageSize)))
</script>

<template>
  <nav class="app-pagination" aria-label="分页">
    <slot>
      <el-pagination
        v-bind="$attrs"
        :total="total"
        :page-size="pageSize"
        :page-sizes="pageSizes"
        :layout="pageSizes ? 'sizes, slot, prev, pager, next, jumper' : 'slot, prev, pager, next, jumper'"
        :pager-count="5"
        prev-text="上一页"
        next-text="下一页"
        background
      >
        <span class="app-pagination-summary">共 {{ total }} {{ unit }} · {{ pageCount }} 页</span>
      </el-pagination>
    </slot>
  </nav>
</template>

