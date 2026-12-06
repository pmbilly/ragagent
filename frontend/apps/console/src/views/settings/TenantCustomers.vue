<template>
  <div class="tenant-customers">
    <div class="section-header">
      <div class="section-header-row">
        <div class="section-header-titlewrap">
          <h2>{{ t('customerAdmin.title') }}</h2>
        </div>
      </div>
      <p class="section-description">{{ t('customerAdmin.description') }}</p>
    </div>

    <div class="customers-list-wrap">
      <div class="customers-list-header">
        <div class="customers-list-titlewrap">
          <span class="customers-list-title">{{ t('customerAdmin.listTitle') }}</span>
          <span class="customers-list-count-badge">{{ total }}</span>
        </div>
        <div class="customers-list-actions">
          <div class="customers-list-search">
            <t-input v-model="keyword" size="small" :placeholder="t('customerAdmin.searchPlaceholder')" clearable>
              <template #prefix-icon><t-icon name="search" /></template>
            </t-input>
          </div>
          <t-select v-model="statusFilter" size="small" clearable class="customers-list-status"
            :placeholder="t('customerAdmin.statusAll')" :options="statusOptions" />
          <t-button size="small" variant="outline" :loading="loading" @click="reload()">
            {{ t('customerAdmin.refresh') }}
          </t-button>
        </div>
      </div>

      <div v-if="loading && rows.length === 0" class="loading-inline">
        <t-loading size="small" />
        <span>{{ t('customerAdmin.loading') }}</span>
      </div>
      <div v-else-if="error" class="error-inline">
        <t-alert theme="error" :message="error">
          <template #operation>
            <t-button size="small" @click="reload">{{ t('customerAdmin.retry') }}</t-button>
          </template>
        </t-alert>
      </div>
      <div v-else-if="filtered.length === 0" class="empty-state">
        <t-empty :title="t('customerAdmin.emptyShort')">
          <template #image>
            <img :src="noDataImage" alt="" class="empty-state-image" />
          </template>
        </t-empty>
      </div>
      <div v-else class="data-table-shell data-table-shell--with-footer">
        <div class="data-table-shell__scroll">
          <t-table row-key="id" :data="filtered" :columns="columns" size="medium" hover stripe :loading="loading">
            <template #customer="{ row }">
              <div class="customer-cell">
                <span class="customer-name">{{ row.displayName || '—' }}</span>
              </div>
            </template>
            <template #status="{ row }">
              <t-tag :theme="row.status === 'active' ? 'success' : 'default'" variant="light">
                {{ row.status === 'active' ? t('customerAdmin.statusActive') : t('customerAdmin.statusDisabled') }}
              </t-tag>
            </template>
            <template #sessionCount="{ row }">{{ row.sessionCount }}</template>
            <template #messageCount="{ row }">{{ row.messageCount }}</template>
            <template #memoryCount="{ row }">{{ row.memoryCount }}</template>
            <template #lastActiveAt="{ row }">{{ row.lastActiveAt ? formatTime(row.lastActiveAt) : '—' }}</template>
            <template #createdAt="{ row }">{{ formatTime(row.createdAt) }}</template>
            <template #op="{ row }">
              <div class="customer-ops">
                <t-switch :value="row.status === 'active'" size="small"
                  @change="(value: boolean) => toggle(row, value)" />
                <t-popconfirm :content="t('customerAdmin.deleteConfirm')" @confirm="remove(row)">
                  <t-button variant="text" theme="danger" size="small">{{ t('common.delete') }}</t-button>
                </t-popconfirm>
              </div>
            </template>
          </t-table>
        </div>
        <div v-if="total > 0" class="data-table-shell__pager">
          <t-pagination v-model="page" v-model:page-size="pageSize" :total="total" size="small"
            show-jumper show-page-number show-page-size :page-size-options="PAGE_SIZE_OPTIONS" />
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { MessagePlugin } from 'tdesign-vue-next'
import noDataImage from '@/assets/img/no-data.svg'
import {
  listCustomers,
  updateCustomer,
  deleteCustomer,
  type CustomerRow,
} from '@/api/customer-admin/index.ts'

const PAGE_SIZE_OPTIONS = [10, 20, 50]

const { t } = useI18n()

const loading = ref(false)
const error = ref('')
const rows = ref<CustomerRow[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const keyword = ref('')
const statusFilter = ref<string>('')

const statusOptions = computed(() => [
  { label: t('customerAdmin.statusActive'), value: 'active' },
  { label: t('customerAdmin.statusDisabled'), value: 'disabled' },
])

const columns = computed(() => [
  { colKey: 'customer', title: t('customerAdmin.colCustomer') },
  { colKey: 'status', title: t('customerAdmin.colStatus'), width: 110 },
  { colKey: 'sessionCount', title: t('customerAdmin.colSessionCount'), width: 100 },
  { colKey: 'messageCount', title: t('customerAdmin.colMessageCount'), width: 100 },
  { colKey: 'memoryCount', title: t('customerAdmin.colMemoryCount'), width: 110 },
  { colKey: 'lastActiveAt', title: t('customerAdmin.colLastActive'), width: 180 },
  { colKey: 'createdAt', title: t('customerAdmin.colCreated'), width: 190 },
  { colKey: 'op', title: t('customerAdmin.colActions'), width: 150 },
])

/** 关键字只匹配用户名（当前页内），与成员管理的搜索口径一致。 */
const filtered = computed(() => {
  const text = keyword.value.trim().toLowerCase()
  return text
    ? rows.value.filter((row: CustomerRow) => (row.displayName || '').toLowerCase().includes(text))
    : rows.value
})

/** 唯一的取数入口：页码 / 页大小 / 状态变化都走这里（状态驱动，避免事件重复触发）。 */
async function load() {
  loading.value = true
  error.value = ''
  try {
    const result = await listCustomers({ page: page.value, size: pageSize.value, status: statusFilter.value })
    rows.value = result.items
    total.value = result.total
  } catch (e) {
    error.value = (e as { message?: string })?.message || t('customerAdmin.loadFailed')
  } finally {
    loading.value = false
  }
}

/** 手动刷新 / 操作后重载：页码已在第一页就直接拉，否则交给 watch（切页会触发一次）。 */
function reload() {
  if (page.value === 1) {
    void load()
  } else {
    page.value = 1
  }
}

async function toggle(row: CustomerRow, enabled: boolean) {
  try {
    await updateCustomer(row.id, { enabled })
    row.status = enabled ? 'active' : 'disabled'
    MessagePlugin.success(t('customerAdmin.saved'))
  } catch (e) {
    MessagePlugin.error((e as { message?: string })?.message || t('customerAdmin.saveFailed'))
    await load()
  }
}

async function remove(row: CustomerRow) {
  try {
    const result = await deleteCustomer(row.id)
    MessagePlugin.success(t('customerAdmin.deleted', {
      n: result.memoriesErased,
      s: result.sessionsDeleted,
    }))
    await load()
  } catch (e) {
    MessagePlugin.error((e as { message?: string })?.message || t('customerAdmin.deleteFailed'))
  }
}

/** 固定 24 小时制（YYYY-MM-DD HH:mm:ss），不受浏览器 locale 的 AM/PM 影响。 */
function formatTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '-'
  const pad = (part: number) => String(part).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

// 页码 / 页大小 / 状态筛选是唯一触发源：任一变化取一次，挂载即取。
watch([page, pageSize, statusFilter], () => {
  void load()
}, { immediate: true })
</script>

<style lang="less" scoped>
.tenant-customers {
  width: 100%;
}

.section-header {
  margin-bottom: 20px;

  h2 {
    font-size: 20px;
    font-weight: 600;
    color: var(--td-text-color-primary);
    margin: 0;
    letter-spacing: -0.02em;
  }

  .section-description {
    color: var(--td-text-color-secondary);
    font-size: 13px;
    line-height: 1.55;
    margin: 8px 0 0;
    max-width: 52rem;
  }
}

.section-header-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.section-header-titlewrap {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  min-width: 0;

  h2 {
    margin: 0;
    line-height: 1.25;
  }
}

.customers-list-wrap {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.customers-list-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 2px;
  flex-wrap: wrap;
}

.customers-list-titlewrap {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.customers-list-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--td-text-color-primary);
}

.customers-list-count-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 20px;
  padding: 0 7px;
  border-radius: 10px;
  background-color: var(--td-bg-color-secondarycontainer);
  color: var(--td-text-color-primary);
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
}

.customers-list-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex: 0 1 auto;
  min-width: 0;
}

.customers-list-search {
  flex: 0 0 14rem;
  width: 14rem;
  min-width: 0;

  :deep(.t-input) {
    width: 100%;
  }
}

.customers-list-status {
  width: 9rem;
}

.customer-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 2px 0;

  .customer-name {
    font-weight: 500;
    font-size: 14px;
    color: var(--td-text-color-primary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

.customer-ops {
  display: flex;
  align-items: center;
  gap: 8px;
}

.data-table-shell {
  overflow-x: auto;
  border-radius: 10px;
  border: 1px solid var(--td-component-stroke);
  background-color: var(--td-bg-color-container);

  &:deep(thead th) {
    font-weight: 600;
    font-size: 13px;
  }

  &:deep(.t-table td),
  &:deep(.t-table th) {
    padding-top: 12px;
    padding-bottom: 12px;
  }
}

.data-table-shell.data-table-shell--with-footer {
  display: flex;
  flex-direction: column;
  overflow: hidden;

  > .data-table-shell__scroll {
    overflow-x: auto;
    min-width: 0;
  }

  > .data-table-shell__pager {
    flex-shrink: 0;
    display: flex;
    justify-content: flex-end;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px 12px;
    padding: 10px 14px;
    border-top: 1px solid var(--td-component-stroke);
    background-color: var(--td-bg-color-container);

    :deep(.t-pagination) {
      flex-wrap: wrap;
      justify-content: flex-end;
      row-gap: 8px;
    }
  }
}

.loading-inline,
.error-inline {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 20px 0 8px;
}

.empty-state-image {
  display: block;
  width: 80px;
  height: auto;
}

// 插画是近白填充：深色主题下反相并提亮，得到深底 + 可见轮廓。
:root[theme-mode='dark'] .empty-state-image {
  filter: invert(1) brightness(2);
}

.empty-state {
  padding: 40px 0 16px;
  display: flex;
  justify-content: center;
}

@media (max-width: 560px) {
  .customers-list-actions {
    width: 100%;
    justify-content: flex-start;
  }

  .customers-list-search {
    flex: 1 1 auto;
    width: auto;
    max-width: none;
  }
}
</style>
