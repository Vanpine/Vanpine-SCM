<template>
  <div class="dashboard">
    <div v-if="loading" class="flex justify-center py-20">
      <div class="flex flex-col items-center gap-3">
        <div class="w-8 h-8 border-4 border-blue-200 border-t-blue-600 rounded-full animate-spin" />
        <span class="text-sm text-gray-400">加载中...</span>
      </div>
    </div>

    <template v-else>
      <!--
        页头欢迎条：精简为单行。
        原右侧「最近登录」显示的是 new Date()（今天日期），登录接口并未返回 lastLoginTime，
        等于把一个假数据当登录时间展示；直接去掉，等后端补字段再加。
        用户/角色信息顶部栏已有，这里只保留一句问候 + 租户与角色标签。
      -->
      <el-card class="welcome-card" shadow="never">
        <div class="welcome-inner">
          <h1>欢迎回来，{{ authStore.user?.realName || authStore.username }}</h1>
          <p>
            <span>{{ authStore.tenantCode }}</span>
            <el-tag v-for="r in (authStore.user?.roleNames || [])" :key="r" size="small" :type="roleTagType(r)">
              {{ r }}
            </el-tag>
            <el-tag v-if="currentRole === 'BOTH'" size="small" type="warning">采购商+供应商</el-tag>
          </p>
        </div>
      </el-card>

      <!-- 核心指标：双身份按采购/供应分组，可点进对应列表 -->
      <div v-for="group in statGroups" :key="group.title || 'default'" class="stat-group">
        <div v-if="group.title" class="group-title">{{ group.title }}</div>
        <el-row :gutter="16" class="stats-row">
          <!-- 列宽按实际卡片数均分：超管 3 张时各占 1/3，不留 1/4 的空白 -->
          <el-col
            v-for="(card, idx) in group.items"
            :key="`${card.label}-${idx}`"
            :xs="12"
            :sm="12"
            :md="24 / Math.max(group.items.length, 1)"
          >
            <el-card
              shadow="never"
              class="stat-card"
              :class="{ 'is-zero': !card.value, 'is-clickable': !!statLink(card) }"
              @click="goLink(statLink(card))"
            >
              <p class="stat-label">{{ card.label }}</p>
              <p class="stat-number">
                {{ card.value }}<small v-if="card.unit">{{ card.unit }}</small>
              </p>
            </el-card>
          </el-col>
        </el-row>
      </div>

      <!-- 待办：全部为 0 时不占版面（没有待办就是没有，不需要一张卡片告诉你「0」） -->
      <el-card v-if="hasTodos" shadow="never" class="section-card">
        <template #header>
          <div class="section-head">
            <span class="section-title">待办事项</span>
            <el-button v-if="todoHomeLink" link type="primary" @click="goLink(todoHomeLink)">查看全部</el-button>
          </div>
        </template>
        <div class="todo-grid">
          <div
            v-for="t in sortedTodos"
            :key="t.label"
            class="todo-item"
            :class="{ 'is-clickable': !!t.link, 'is-zero': Number(t.count) === 0 }"
            @click="goLink(t.link)"
          >
            <span class="todo-label">{{ t.label }}</span>
            <span class="todo-count" :class="todoCountClass(t)">{{ t.count }}</span>
          </div>
        </div>
      </el-card>

      <!--
        地缘风险监控：从页面最底部提到这里。
        它是本工作台唯一带实时数据的监控区（60s 轮询 + 世界地图 + 事件流），
        原来排在「快捷入口/近期动态」之后，需要滚动才能看到，价值被埋没。
      -->
      <RiskIntelPanel
        :risk-intel="data.riskIntel || {}"
        :risk-hours="riskHours"
        :can-operate="canOperate"
        :live="live"
        @update:risk-hours="handleRiskHoursChange"
        @refresh="loadDashboard"
      />

      <el-row :gutter="16" class="bottom-row">
        <!-- 近期动态为空时（超管恒为空）快捷入口占满整行，不留半屏空白 -->
        <el-col :xs="24" :md="hasActivities ? 8 : 24">
          <el-card shadow="never" class="section-card">
            <template #header><span class="section-title">快捷入口</span></template>
            <div class="quick-grid">
              <button
                v-for="link in quickActions"
                :key="link.path"
                type="button"
                class="quick-item"
                @click="goLink(link.path)"
              >
                <el-icon class="quick-icon"><component :is="link.icon" /></el-icon>
                <span>{{ link.label }}</span>
              </button>
            </div>
          </el-card>
        </el-col>
        <el-col v-if="hasActivities" :xs="24" :md="16">
          <el-card shadow="never" class="section-card">
            <template #header><span class="section-title">近期动态</span></template>
            <div class="activity-list">
              <div
                v-for="(act, i) in data.recentActivities"
                :key="i"
                class="activity-item"
                :class="{ 'is-clickable': !!act.link }"
                @click="goLink(act.link)"
              >
                <span class="activity-desc">{{ act.desc }}</span>
                <span class="activity-time">{{ act.time }}</span>
              </div>
            </div>
          </el-card>
        </el-col>
      </el-row>
    </template>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { usePermissionStore } from '@/stores/permission'
import { fetchDashboardStats } from '@/api/dashboard'
import RiskIntelPanel from './components/RiskIntelPanel.vue'
import { useDashboardPolling } from '@/composables/useDashboardPolling'
import { ROLE_TAG_TYPE_MAP } from '@/constants'
import {
  Document,
  Histogram,
  List,
  Notebook,
  OfficeBuilding,
  Search,
  Setting,
  Stamp,
  User,
} from '@element-plus/icons-vue'

const router = useRouter()
const authStore = useAuthStore()
const permissionStore = usePermissionStore()

const loading = ref(true)
const dashboardData = ref({ stats: [], todos: [], recentActivities: [] })
/** 地缘风险地图窗口（小时）：24 / 168 / 720 */
const riskHours = ref(24)

/** 后端未带 link 时按指标名兜底，保证卡片可跳转 */
const STAT_LINK_FALLBACK = {
  进行中询盘: '/procurement/inquiry',
  待比价询盘: '/procurement/compare',
  进行中合同: '/procurement/contract',
  待验收交付: '/delivery/manage/acceptance',
  待报价询盘: '/procurement/inquiry',
  已中标: '/procurement/inquiry',
  待发货: '/delivery/manage/shipment',
  租户总数: '/admin/tenant',
  待审核入驻: '/admin/application',
}

/** 快捷入口：图标+文字宫格（路由属前端信息） */
const QUICK_ACTIONS = {
  SUPER_ADMIN: [
    { path: '/admin/application', label: '入驻审核', icon: Stamp },
    { path: '/admin/tenant', label: '租户管理', icon: OfficeBuilding },
    { path: '/admin/audit-log', label: '操作日志', icon: List },
  ],
  TENANT_ADMIN: [
    { path: '/admin/user', label: '用户管理', icon: User },
    { path: '/admin/role', label: '角色管理', icon: Setting },
  ],
  BUYER: [
    { path: '/procurement/inquiry', label: '创建询盘', icon: Document },
    { path: '/procurement/compare', label: '比价管理', icon: Histogram },
    { path: '/procurement/contract', label: '合同管理', icon: Notebook },
    { path: '/matching/requirement', label: '找供应商', icon: Search },
  ],
  SUPPLIER: [
    { path: '/procurement/inquiry', label: '报价管理', icon: Document },
    { path: '/procurement/contract', label: '合同管理', icon: Notebook },
    { path: '/matching/requirement', label: '找需求', icon: Search },
  ],
  BOTH: [
    { path: '/procurement/inquiry', label: '询盘管理', icon: Document },
    { path: '/procurement/compare', label: '比价管理', icon: Histogram },
    { path: '/procurement/contract', label: '合同管理', icon: Notebook },
    { path: '/matching/requirement', label: '找供应商', icon: Search },
  ],
}

function roleTagType(roleName) {
  return ROLE_TAG_TYPE_MAP[roleName] || 'info'
}

const currentRole = computed(() => {
  const roles = permissionStore.roles
  if (roles.includes('SUPER_ADMIN')) return 'SUPER_ADMIN'
  const isBuyer = roles.includes('BUYER') || roles.includes('BUYER_ADMIN')
  const isSupplier = roles.includes('SUPPLIER') || roles.includes('SUPPLIER_ADMIN')
  if (roles.includes('TENANT_ADMIN') || (isBuyer && isSupplier)) return 'BOTH'
  if (isBuyer) return 'BUYER'
  if (isSupplier) return 'SUPPLIER'
  return 'DEFAULT'
})

const data = computed(() => dashboardData.value)

const quickActions = computed(() => QUICK_ACTIONS[currentRole.value] || [])

/** 双身份拆成采购/供应两组；后端无 group 时按 8 条指标兜底切分 */
const statGroups = computed(() => {
  const stats = data.value.stats || []
  if (!stats.length) return []
  if (stats.some((s) => s.group)) {
    const order = []
    const map = new Map()
    stats.forEach((s) => {
      const key = s.group || ''
      if (!map.has(key)) {
        const g = { title: key, items: [] }
        map.set(key, g)
        order.push(g)
      }
      map.get(key).items.push(s)
    })
    if (order.length === 1) order[0].title = ''
    return order
  }
  if (currentRole.value === 'BOTH' && stats.length === 8) {
    return [
      { title: '采购', items: stats.slice(0, 4) },
      { title: '供应', items: stats.slice(4) },
    ]
  }
  return [{ title: '', items: stats }]
})

/** 有数优先、高优先级优先，0 沉底但不隐藏 */
const sortedTodos = computed(() => {
  const list = [...(data.value.todos || [])]
  return list.sort((a, b) => {
    const az = Number(a.count) === 0 ? 1 : 0
    const bz = Number(b.count) === 0 ? 1 : 0
    if (az !== bz) return az - bz
    const ap = a.priority === 'high' ? 0 : 1
    const bp = b.priority === 'high' ? 0 : 1
    return ap - bp
  })
})

const todoHomeLink = computed(() => {
  const hit = sortedTodos.value.find((t) => Number(t.count) > 0 && t.link) || sortedTodos.value.find((t) => t.link)
  return hit?.link || ''
})

/** 有待办才渲染待办卡片：全部为 0 时一张写着「0」的卡片只是噪音 */
const hasTodos = computed(() => sortedTodos.value.some((t) => Number(t.count) > 0))

/** 有动态才渲染近期动态卡片，把空间让给快捷入口（超管的近期动态后端恒为空） */
const hasActivities = computed(() => (data.value.recentActivities?.length || 0) > 0)

function statLink(card) {
  return card?.link || STAT_LINK_FALLBACK[card?.label] || ''
}

function todoCountClass(t) {
  if (Number(t.count) === 0) return 'zero'
  return t.priority === 'high' ? 'high' : 'medium'
}

function goLink(link) {
  if (link) router.push(link)
}

/** 地缘风险的运维入口（立即采集 / 生成日报）只对超管开放，与后端 @PreAuthorize 口径一致 */
const canOperate = computed(() => currentRole.value === 'SUPER_ADMIN')

/** 拉一次工作台数据（首屏与轮询共用） */
async function loadDashboard() {
  const res = await fetchDashboardStats(currentRole.value, riskHours.value)
  dashboardData.value = res?.data || { stats: [], todos: [], recentActivities: [] }
}

onMounted(async () => {
  try {
    await loadDashboard()
  } catch {
    dashboardData.value = { stats: [], todos: [], recentActivities: [] }
  } finally {
    // 骨架只给首屏看；后续轮询静默覆盖数据，不闪骨架
    loading.value = false
  }
})

// 60 秒轮询：地缘风险要求「实时监控」，其余指标顺带一起刷新。
// 页面切到后台时自动跳过，卸载时清定时器（见 composables/useDashboardPolling）
const { live } = useDashboardPolling(async () => {
  if (loading.value) return // 首屏还没回来就别并发重复请求
  await loadDashboard()
})

/** 切换地图窗口：带新参数立刻重拉一次，不必等下一轮轮询 */
async function handleRiskHoursChange(hours) {
  riskHours.value = hours
  try {
    await loadDashboard()
  } catch {
    /* 拦截器已统一提示，这里只做状态恢复 */
  }
}
</script>

<style scoped>
.dashboard {
  width: 100%;
}

.welcome-card {
  margin-bottom: 16px;
  background: linear-gradient(135deg, #1a2332 0%, #1e3048 100%);
  border-color: transparent !important;
}

.welcome-card :deep(.el-card__body) {
  padding: 16px 24px;
}

/* 单行布局：问候语与租户/角色标签并排，不再占两行 */
.welcome-inner {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}

.welcome-inner h1 {
  color: #fff;
  font-size: 17px;
  font-weight: 600;
  margin: 0;
}

.welcome-inner p {
  color: rgba(255, 255, 255, 0.55);
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin: 0;
}

.stat-group {
  margin-bottom: 8px;
}

.group-title {
  margin: 0 0 8px 2px;
  font-size: 14px;
  font-weight: 500;
  color: rgba(0, 0, 0, 0.65);
}

.stats-row :deep(.el-col) {
  margin-bottom: 16px;
}

.stat-card {
  height: 100%;
  background: #ffffff !important;
  --el-card-bg-color: #ffffff;
  transition: border-color 0.2s;
}

.stat-card :deep(.el-card__body) {
  padding: 16px 20px 20px;
  background: #ffffff;
}

.stat-label {
  margin: 0 0 8px;
  font-size: 14px;
  color: rgba(0, 0, 0, 0.45);
  line-height: 22px;
}

.stat-number {
  margin: 0;
  font-size: 24px;
  font-weight: 500;
  color: rgba(0, 0, 0, 0.88);
  line-height: 32px;
  font-variant-numeric: tabular-nums;
}

.stat-card.is-zero .stat-number {
  color: rgba(0, 0, 0, 0.25);
}

.stat-number small {
  font-size: 14px;
  color: rgba(0, 0, 0, 0.45);
  font-weight: 400;
  margin-left: 4px;
}

.stat-card.is-clickable {
  cursor: pointer;
}

.stat-card.is-clickable:hover {
  border-color: #0066ff !important;
}

.section-card {
  margin-bottom: 16px;
  background: #ffffff !important;
  --el-card-bg-color: #ffffff;
}

.section-card :deep(.el-card__header) {
  padding: 16px 24px;
  border-bottom-color: #f0f0f0 !important;
}

.section-card :deep(.el-card__body) {
  padding: 8px 24px 16px;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.section-title {
  font-size: 16px;
  font-weight: 500;
  color: rgba(0, 0, 0, 0.88);
}

.bottom-row :deep(.el-col) {
  margin-bottom: 16px;
}

.todo-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 32px;
}

.todo-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 0;
  border-bottom: 1px solid #f0f0f0;
}

.todo-item.is-clickable {
  cursor: pointer;
}

.todo-item.is-clickable:hover .todo-label {
  color: #0066ff;
}

.todo-item.is-zero .todo-label {
  color: rgba(0, 0, 0, 0.45);
}

.todo-label {
  min-width: 0;
  font-size: 14px;
  color: rgba(0, 0, 0, 0.88);
  line-height: 22px;
}

.todo-count {
  flex-shrink: 0;
  font-size: 16px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  line-height: 1;
}

.todo-count.high {
  color: #ff4d4f;
}

.todo-count.medium {
  color: rgba(0, 0, 0, 0.88);
}

.todo-count.zero {
  color: rgba(0, 0, 0, 0.25);
}

.quick-grid {
  display: grid;
  /* auto-fit：卡片变宽（近期动态为空时占满整行）时按钮均分整行，不会挤在左边留半屏空白 */
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: 12px;
  padding: 8px 0 8px;
}

.quick-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  margin: 0;
  padding: 16px 8px;
  border: 1px solid #f0f0f0;
  border-radius: 8px;
  background: #fff;
  color: rgba(0, 0, 0, 0.88);
  font-size: 14px;
  line-height: 22px;
  font-family: inherit;
  cursor: pointer;
  appearance: none;
  transition: border-color 0.2s, color 0.2s;
}

.quick-item:hover {
  border-color: #0066ff;
  color: #0066ff;
}

.quick-icon {
  font-size: 22px;
  color: #0066ff;
}

.activity-list {
  display: flex;
  flex-direction: column;
}

.activity-item {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 0;
  border-bottom: 1px solid #f0f0f0;
}

.activity-item:last-child {
  border-bottom: none;
}

.activity-item.is-clickable {
  cursor: pointer;
}

.activity-item.is-clickable:hover .activity-desc {
  color: #0066ff;
}

.activity-desc {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  color: rgba(0, 0, 0, 0.88);
  line-height: 22px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.activity-time {
  flex-shrink: 0;
  padding-top: 1px;
  font-size: 14px;
  color: rgba(0, 0, 0, 0.45);
  white-space: nowrap;
}

@media (max-width: 768px) {
  .todo-grid {
    grid-template-columns: 1fr;
  }
}
</style>
