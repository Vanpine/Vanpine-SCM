<template>
  <el-card shadow="never" class="risk-panel">
    <template #header>
      <div class="panel-head">
        <div class="panel-title-wrap">
          <span class="panel-title">地缘风险监控</span>
          <span class="live-badge" :class="{ 'is-live': live }">
            <i class="live-dot" />
            {{ live ? '实时监控中' : '已暂停' }}
          </span>
          <span v-if="updatedText" class="panel-sub">数据截至 {{ updatedText }}</span>
        </div>
        <div class="panel-actions">
          <el-radio-group :model-value="riskHours" size="small" @update:model-value="onWindowChange">
            <el-radio-button v-for="opt in WINDOW_OPTIONS" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </el-radio-button>
          </el-radio-group>
          <el-dropdown v-if="canOperate" trigger="click" @command="handleCommand">
            <el-button size="small" :icon="MoreFilled" :loading="operating" />
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="collect">立即采集</el-dropdown-item>
                <el-dropdown-item command="digest">生成日报</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>
    </template>

    <!-- KPI：口径与后端一致，高危固定按近 24 小时 -->
    <div class="kpi-row">
      <div v-for="kpi in kpis" :key="kpi.label" class="kpi-item">
        <span class="kpi-label">{{ kpi.label }}</span>
        <span class="kpi-value" :class="kpi.tone">{{ kpi.value }}<small>{{ kpi.unit }}</small></span>
      </div>
    </div>

    <el-row :gutter="16" class="body-row">
      <el-col :xs="24" :lg="16">
        <div class="map-box">
          <RiskIntelMap :countries="countries" @select-country="onSelectCountry" />
        </div>
        <div class="legend">
          <span class="legend-title">最高严重度</span>
          <span v-for="band in SEVERITY_BANDS" :key="band.label" class="legend-item">
            <i :style="{ background: band.color }" />{{ band.label }} {{ band.range }}
          </span>
          <span class="legend-hint">滚轮缩放 · 拖拽平移 · 点击国家筛选</span>
        </div>
      </el-col>

      <el-col :xs="24" :lg="8">
        <div class="feed-head">
          <span class="feed-title">最新风险动态</span>
          <span class="feed-count">{{ latest.length }} 条</span>
        </div>
        <div v-if="latest.length" class="feed-list">
          <a
            v-for="item in latest"
            :key="item.id"
            class="feed-item"
            :href="item.url"
            target="_blank"
            rel="noopener noreferrer"
          >
            <span class="feed-bar" :style="{ background: severityColor(item.severity) }" />
            <div class="feed-body">
              <div class="feed-meta">
                <span class="feed-severity" :style="{ color: severityColor(item.severity) }">
                  {{ item.severity }}
                </span>
                <el-tag size="small" effect="plain" :type="eventTypeTag(item.eventType)">
                  {{ EVENT_TYPE_MAP[item.eventType] || item.eventType || '其他' }}
                </el-tag>
                <span v-if="item.countryNameZh" class="feed-country">{{ item.countryNameZh }}</span>
              </div>
              <div class="feed-title-text">{{ item.title }}</div>
              <div class="feed-time">{{ relativeTime(item.publishedAt) }} · 原文 ↗</div>
            </div>
          </a>
        </div>
        <el-empty v-else :image-size="60" description="当前窗口内暂无风险事件" />
      </el-col>
    </el-row>

    <!-- 完整事件列表：筛选 + 分页，走独立接口（非轮询） -->
    <div class="list-head">
      <div class="list-title-wrap">
        <span class="list-title">风险事件</span>
        <!-- 地图按窗口统计、列表按全时段，口径不同必须写明，否则用户会发现数字对不上 -->
        <span class="list-sub">全时段 · 点击地图国家可按国家筛选</span>
      </div>
      <div class="list-filters">
        <el-tag v-if="countryFilter" closable size="small" type="warning" @close="clearCountry">
          国家：{{ countryName }}
        </el-tag>
        <el-input
          v-model="searchForm.keyword"
          placeholder="标题 / 摘要"
          clearable
          style="width: 200px"
          @keyup.enter="handleSearch"
          @clear="handleSearch"
        />
        <el-select
          v-model="searchForm.eventType"
          placeholder="全部类型"
          clearable
          style="width: 150px"
          @change="handleSearch"
        >
          <el-option v-for="item in EVENT_TYPE_OPTIONS" :key="item.value" :label="item.label" :value="item.value" />
        </el-select>
        <!--
          数据源筛选：各源量级差两个数量级（OFAC 制裁名单 1.9 万条 vs Federal Register 19 条），
          不按源筛的话「名单条目」会把真正的风险事件完全淹没。
          无产出的源（如当前采集失败的 GDELT）保留在选项里并置灰，标成「无数据」——
          隐藏的话用户会以为是筛选没生效，而不是该源本身没数据。
        -->
        <el-select
          v-model="searchForm.sourceCode"
          placeholder="全部数据源"
          clearable
          style="width: 230px"
          @change="handleSearch"
        >
          <el-option
            v-for="item in sourceOptions"
            :key="item.sourceCode"
            :label="sourceLabel(item)"
            :value="item.sourceCode"
            :disabled="!item.eventCount"
          />
        </el-select>
        <!--
          严重度按色阶档位选，与地图图例同一份 SEVERITY_BANDS，不再用 0-100 数字输入框：
          数字框既不知道档位边界，也和地图上的色阶对不上。
          最低档「<50」不作为筛选项 —— 它等价于不筛选。
        -->
        <el-select
          v-model="searchForm.minSeverity"
          placeholder="全部严重度"
          clearable
          style="width: 160px"
          @change="handleSearch"
        >
          <el-option
            v-for="band in SEVERITY_FILTER_OPTIONS"
            :key="band.min"
            :label="`${band.label} ${band.range}`"
            :value="band.min"
          />
        </el-select>
        <el-button :icon="Refresh" @click="fetchList">刷新</el-button>
      </div>
    </div>

    <el-table v-loading="listLoading" :data="list" border stripe class="risk-table">
      <!--
        标题不设 show-overflow-tooltip：风险标题常见上百字符（实测最长 247），
        省略号会让用户看不到关键信息。改为自动换行 + 宽列，必要时表格自身出横向滚动条。
      -->
      <el-table-column label="标题" min-width="420">
        <template #default="{ row }">
          <el-link v-if="row.url" type="primary" :href="row.url" target="_blank" rel="noopener noreferrer">
            {{ row.title }}
          </el-link>
          <span v-else>{{ row.title }}</span>
        </template>
      </el-table-column>
      <el-table-column label="类型" width="110" align="center">
        <template #default="{ row }">
          <el-tag :type="eventTypeTag(row.eventType)" size="small" effect="plain">
            {{ EVENT_TYPE_MAP[row.eventType] || row.eventType || '-' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="严重度" width="90" align="center">
        <template #default="{ row }">
          <span :style="{ color: severityColor(row.severity), fontWeight: 600 }">{{ row.severity ?? '-' }}</span>
        </template>
      </el-table-column>
      <!-- 来源名最长 "US Federal Register API"，180 起保证完整显示 -->
      <el-table-column prop="sourceName" label="来源" min-width="190">
        <template #default="{ row }">{{ row.sourceName || row.sourceCode || '-' }}</template>
      </el-table-column>
      <!-- formatDateTime 输出 19 个字符 "YYYY-MM-DD HH:mm:ss"，170 才不会被截 -->
      <el-table-column label="发布时间" min-width="170">
        <template #default="{ row }">{{ row.publishedAt ? formatDateTime(row.publishedAt) : '-' }}</template>
      </el-table-column>
      <template #empty>
        <el-empty :image-size="60" :description="hasFilter ? '未找到匹配的风险事件' : '暂无地缘风险事件'" />
      </template>
    </el-table>

    <div class="pagination-wrap">
      <el-pagination
        v-model:current-page="pageNum"
        v-model:page-size="pageSize"
        :page-sizes="PAGE_SIZE_OPTIONS"
        :total="total"
        layout="total, sizes, prev, pager, next"
        @current-change="fetchList"
        @size-change="handleSearch"
      />
    </div>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { MoreFilled, Refresh } from '@element-plus/icons-vue'
import RiskIntelMap from './RiskIntelMap.vue'
import { listRiskIntelEvents, listRiskIntelSources, collectRiskIntelEvents, generateRiskIntelDigest } from '@/api/risk-intel'
import { SEVERITY_BANDS, severityColor } from '@/constants/map'
import { PAGE_SIZE_OPTIONS } from '@/constants'
import { formatDateTime, parseServerTime } from '@/utils/datetime'

/**
 * 工作台 · 地缘风险指挥中心
 * <p>
 * 数据分工：
 * - KPI / 地图 / 最新动态 由父组件轮询 /api/admin/dashboard 拿到，作为 riskIntel prop 传入；
 * - 事件列表带筛选分页，走独立的 /api/admin/risk-intel/events（非轮询，用户操作触发）。
 *   列表不进 BFF 聚合是因为它是单服务查询，经平台域代理只会多一跳。
 */

const props = defineProps({
  /** 父组件轮询得到的 riskIntel 概览 */
  riskIntel: { type: Object, default: () => ({}) },
  /** 地图窗口（小时）：24 / 168 / 720 */
  riskHours: { type: Number, default: 24 },
  /** 超管才显示「立即采集 / 生成日报」 */
  canOperate: { type: Boolean, default: false },
  /** 是否处于实时轮询状态（页面可见且有定时器） */
  live: { type: Boolean, default: true },
})

const emit = defineEmits(['update:riskHours', 'refresh'])

/** 与后端 RiskEventType 枚举一一对应，改一处必须同步改另一处 */
const EVENT_TYPE_OPTIONS = [
  { value: 'EXPORT_CONTROL', label: '出口管制' },
  { value: 'SANCTION', label: '制裁' },
  { value: 'TARIFF', label: '关税' },
  { value: 'POLICY', label: '政策法规' },
  { value: 'ROUTE_DISRUPTION', label: '航线中断' },
  { value: 'PORT_CONGESTION', label: '港口拥堵' },
  { value: 'CONFLICT', label: '地缘冲突' },
  { value: 'WEATHER', label: '灾害天气' },
  { value: 'OTHER', label: '其他' },
]
const EVENT_TYPE_MAP = Object.fromEntries(EVENT_TYPE_OPTIONS.map((item) => [item.value, item.label]))

const WINDOW_OPTIONS = [
  { value: 24, label: '24 小时' },
  { value: 168, label: '7 天' },
  { value: 720, label: '30 天' },
]

// 严重度色阶统一由 @/constants/map 提供（地图填充、图例、事件流共用一份，避免三处口径漂移）
/** 严重度筛选项：剔除最低档「<50」—— 它与「不筛选」等价，留着只会让人以为筛掉了什么 */
const SEVERITY_FILTER_OPTIONS = SEVERITY_BANDS.filter((band) => band.min > 0)

const countries = computed(() => props.riskIntel?.countries || [])
const latest = computed(() => props.riskIntel?.latest || [])

const kpis = computed(() => [
  { label: '近24h高危事件', value: props.riskIntel?.highSeverity24h ?? 0, unit: '条', tone: 'is-danger' },
  { label: '今日新增风险', value: props.riskIntel?.todayNew ?? 0, unit: '条', tone: 'is-normal' },
  { label: '涉及国家/地区', value: props.riskIntel?.countryCount ?? 0, unit: '个', tone: 'is-normal' },
  { label: '数据源覆盖', value: props.riskIntel?.sourceCount ?? 0, unit: '个', tone: 'is-normal' },
])

const updatedText = computed(() => (lastUpdatedAt.value ? relativeTime(lastUpdatedAt.value) : ''))

/** 记录最近一次概览更新的时间（后端 DTO 不带 updatedAt，由前端在数据变化时打点） */
const lastUpdatedAt = ref('')
watch(
  () => props.riskIntel,
  (val) => {
    if (val && (val.countries || val.latest)) lastUpdatedAt.value = new Date().toISOString()
  },
)

// ==================== 列表（筛选 + 分页） ====================

const searchForm = reactive({ keyword: '', eventType: '', minSeverity: undefined, sourceCode: '' })
const countryFilter = ref('')
const list = ref([])
const listLoading = ref(false)
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const operating = ref(false)
/** 数据源选项：[{ sourceCode, sourceName, eventCount }]，由后端连表统计，含 0 条源 */
const sourceOptions = ref([])

const hasFilter = computed(
  () =>
    Boolean(searchForm.keyword) ||
    Boolean(searchForm.eventType) ||
    searchForm.minSeverity != null ||
    Boolean(searchForm.sourceCode) ||
    Boolean(countryFilter.value),
)

/** 数据源下拉文案：带上条数才知道各源量级，0 条的显式标「无数据」 */
function sourceLabel(item) {
  return item.eventCount ? `${item.sourceName}（${item.eventCount}）` : `${item.sourceName}（无数据）`
}

/** 地图点国家后，用该国中文名做标签展示（地图只回传 ISO2） */
const countryName = computed(() => {
  const hit = countries.value.find((item) => item.countryCode === countryFilter.value)
  return hit?.nameZh || countryFilter.value
})

onMounted(() => {
  fetchList()
  loadSources()
})

/**
 * 拉取数据源选项
 * <p>只在挂载时取一次：源清单来自 risk_intel_source 配置表，不随事件数据变化。
 */
async function loadSources() {
  try {
    const res = await listRiskIntelSources()
    sourceOptions.value = res?.data || []
  } catch {
    /* 拦截器已统一弹错；下拉为空时用户仍可用其它筛选条件 */
  }
}

async function fetchList() {
  listLoading.value = true
  try {
    const res = await listRiskIntelEvents({
      page: pageNum.value,
      pageSize: pageSize.value,
      keyword: searchForm.keyword || undefined,
      eventType: searchForm.eventType || undefined,
      minSeverity: searchForm.minSeverity ?? undefined,
      sourceCode: searchForm.sourceCode || undefined,
      country: countryFilter.value || undefined,
    })
    list.value = res?.data?.records || []
    total.value = res?.data?.total || 0
  } catch {
    /* 拦截器已统一弹错，组件只做状态恢复 */
  } finally {
    listLoading.value = false
  }
}

function handleSearch() {
  pageNum.value = 1
  fetchList()
}

function onSelectCountry(iso2) {
  // 再点同一个国家视为取消筛选，避免用户找不到怎么退回去
  countryFilter.value = countryFilter.value === iso2 ? '' : iso2
  handleSearch()
}

function clearCountry() {
  countryFilter.value = ''
  handleSearch()
}

function onWindowChange(hours) {
  // 窗口由父组件持有（轮询参数），这里只上报，父组件负责带新参数重新拉概览
  emit('update:riskHours', hours)
}

async function handleCommand(command) {
  operating.value = true
  try {
    if (command === 'collect') {
      await collectRiskIntelEvents()
      ElMessage.info('采集任务已在后台启动，全量名单源可能耗时数分钟')
    } else if (command === 'digest') {
      const res = await generateRiskIntelDigest()
      ElMessage.success(res?.data?.digestDate ? `${res.data.digestDate} 日报生成成功` : '日报生成成功')
    }
    emit('refresh')
  } catch {
    /* 拦截器已统一弹错 */
  } finally {
    operating.value = false
  }
}

// ==================== 展示工具 ====================

function eventTypeTag(eventType) {
  return ['CONFLICT', 'SANCTION', 'EXPORT_CONTROL'].includes(eventType) ? 'danger' : 'warning'
}

/** 相对时间：实时流里「3 分钟前」比绝对时间更有用 */
function relativeTime(value) {
  // 后端时间不带时区，必须按东八区解析，否则非东八区的浏览器算出来是错的
  const target = parseServerTime(value)
  if (!target) return '-'
  const diffMinutes = Math.floor((Date.now() - target.getTime()) / 60000)
  // 负数说明时间在未来（数据源时钟偏差），按"刚刚"处理，避免出现"-3 分钟前"
  if (diffMinutes < 1) return '刚刚'
  if (diffMinutes < 60) return `${diffMinutes} 分钟前`
  const diffHours = Math.floor(diffMinutes / 60)
  if (diffHours < 24) return `${diffHours} 小时前`
  const diffDays = Math.floor(diffHours / 24)
  if (diffDays < 30) return `${diffDays} 天前`
  return formatDateTime(value)
}
</script>

<style scoped>
.risk-panel {
  margin-top: 16px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}

.panel-title-wrap {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.panel-title {
  font-size: 15px;
  font-weight: 600;
  color: #1f2d3d;
}

.panel-sub {
  font-size: 12px;
  color: #9aa5b1;
}

.live-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: #9aa5b1;
}

.live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #c0c4cc;
}

.live-badge.is-live {
  color: #67c23a;
}

.live-badge.is-live .live-dot {
  background: #67c23a;
  box-shadow: 0 0 0 3px rgba(103, 194, 58, 0.18);
  animation: risk-pulse 2s infinite;
}

@keyframes risk-pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.35;
  }
}

.panel-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.kpi-row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 16px;
}

.kpi-item {
  padding: 12px 16px;
  border-radius: 8px;
  background: #f7f9fc;
  border: 1px solid #edf0f5;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.kpi-label {
  font-size: 12px;
  color: #8492a6;
}

.kpi-value {
  font-size: 22px;
  font-weight: 700;
  color: #1f2d3d;
  line-height: 1.1;
}

.kpi-value.is-danger {
  color: #f56c6c;
}

.kpi-value small {
  font-size: 12px;
  font-weight: 400;
  color: #9aa5b1;
  margin-left: 3px;
}

.body-row {
  margin-bottom: 8px;
}

.map-box {
  /* 换成街道级底图后需要更高的视口，488 太小；与右侧事件流保持同高 */
  height: 560px;
  border: 1px solid #edf0f5;
  border-radius: 8px;
  overflow: hidden;
}

.legend {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding: 8px 2px 0;
  font-size: 12px;
  color: #8492a6;
}

.legend-title {
  color: #9aa5b1;
}

.legend-hint {
  margin-left: auto;
  color: #b3bcc8;
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.legend-item i {
  width: 10px;
  height: 10px;
  border-radius: 2px;
  display: inline-block;
}

.feed-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.feed-title {
  font-size: 13px;
  font-weight: 600;
  color: #1f2d3d;
}

.feed-count {
  font-size: 12px;
  color: #9aa5b1;
}

.feed-list {
  height: 560px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-right: 4px;
}

.feed-item {
  display: flex;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #fafbfc;
  border: 1px solid #edf0f5;
  text-decoration: none;
  transition: background 0.15s, border-color 0.15s;
}

.feed-item:hover {
  background: #f2f6ff;
  border-color: #d6e4ff;
}

.feed-bar {
  width: 3px;
  border-radius: 2px;
  flex-shrink: 0;
}

.feed-body {
  min-width: 0;
  flex: 1;
}

.feed-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.feed-severity {
  font-size: 13px;
  font-weight: 700;
}

.feed-country {
  font-size: 12px;
  color: #8492a6;
}

.feed-title-text {
  font-size: 13px;
  color: #303133;
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.feed-time {
  margin-top: 4px;
  font-size: 12px;
  color: #9aa5b1;
}

.list-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin: 18px 0 10px;
}

.list-title {
  font-size: 14px;
  font-weight: 600;
  color: #1f2d3d;
}

.list-title-wrap {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
}

.list-sub {
  font-size: 12px;
  color: #9aa5b1;
}

.list-filters {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

@media (max-width: 1200px) {
  .kpi-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>

<!--
  表格单元格样式必须写在非 scoped 块里：Element Plus 的 .cell 是子组件内部节点，
  scoped 样式打不进去，用 :deep() 又与本项目「非 scoped + 命名空间 class」的约定不符。
-->
<style>
/* 标题/来源等文本列自动换行，长内容不再被省略号吃掉；列总宽超出容器时表格自身出横向滚动条 */
.risk-table .el-table__body .cell {
  white-space: normal !important;
  word-break: break-word !important;
  line-height: 1.5;
}

/* 长标题换行后给每行一个下限，避免只有单行时行高被压得过挤 */
.risk-table .el-table__body td {
  vertical-align: top;
}
</style>
