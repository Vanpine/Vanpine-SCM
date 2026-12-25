<template>
  <div class="risk-map-wrap">
    <div ref="chartRef" class="risk-map" />
    <!-- 缩放控件：滚轮/拖拽可自由缩放平移，这里给不方便用滚轮的用户一个明确入口 -->
    <div v-if="hasData" class="map-tools">
      <button type="button" title="放大" @click="zoomBy(1.4)">+</button>
      <button type="button" title="缩小" @click="zoomBy(1 / 1.4)">−</button>
      <button type="button" class="is-reset" title="重置视图" @click="resetView">重置</button>
    </div>
    <!-- 无数据时不渲染灰地图：空地图会被误读成「全球无风险」 -->
    <div v-if="!hasData" class="risk-map-empty">
      <el-empty :image-size="72" description="当前窗口内暂无带国家信息的地缘风险事件" />
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts/core'
import { MapChart } from 'echarts/charts'
import { TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

// 按需引入：只注册地图 + tooltip + Canvas 渲染器，避免打进整包 echarts（约 1MB）
echarts.use([MapChart, TooltipComponent, CanvasRenderer])

/**
 * 地缘风险世界地图 —— 国家级 choropleth
 * <p>
 * 为什么只到国家级：事件数据里没有经纬度，坐标级点位做不了。色阶用「该国最高严重度」，
 * 数字标注事件数 —— 不自造复合评分（单一数据源训不出可信权重）。
 * <p>
 * 地图 geojson 已预处理成 properties.name = ISO2 码（见 assets/map/world.json），
 * 与后端返回的 countryCode 直接对齐，运行时不需要再做国家名匹配。
 */

const props = defineProps({
  /** 后端 riskIntel.countries：[{ countryCode, nameZh, eventCount, highCount, maxSeverity }] */
  countries: { type: Array, default: () => [] },
})

const emit = defineEmits(['select-country'])

const MAP_NAME = 'world-risk'
/** 缩放上限，与 series.scaleLimit.max 保持一致 */
const MAX_ZOOM = 12
const chartRef = ref(null)
let chart = null
let resizeObserver = null

const hasData = computed(() => props.countries.length > 0)

/** 严重度 → 色阶（阈值与后端 HIGH=75 / MEDIUM=50 分级保持一致） */
const SEVERITY_BANDS = [
  { min: 85, color: '#c0392b', label: '极高' },
  { min: 75, color: '#e67e22', label: '高' },
  { min: 65, color: '#f1c40f', label: '中高' },
  { min: 50, color: '#5dade2', label: '中' },
  { min: 0, color: '#aeb6bf', label: '低' },
]

function colorOf(severity) {
  return SEVERITY_BANDS.find((band) => severity >= band.min)?.color || '#aeb6bf'
}

/**
 * 地图 geojson 只注册一次。
 * 用动态 import 让 396KB 的地图数据单独成 chunk，不拖慢工作台首屏。
 */
let mapReadyPromise = null
function ensureMapRegistered() {
  if (!mapReadyPromise) {
    mapReadyPromise = import('@/assets/map/world.json').then((mod) => {
      echarts.registerMap(MAP_NAME, mod.default || mod)
    })
  }
  return mapReadyPromise
}

function buildOption() {
  const data = props.countries.map((item) => ({
    name: item.countryCode,
    value: item.maxSeverity,
    nameZh: item.nameZh,
    eventCount: item.eventCount,
    highCount: item.highCount,
    maxSeverity: item.maxSeverity,
    itemStyle: { areaColor: colorOf(item.maxSeverity) },
  }))

  return {
    backgroundColor: 'transparent',
    tooltip: {
      trigger: 'item',
      borderWidth: 0,
      backgroundColor: 'rgba(26, 35, 50, 0.92)',
      textStyle: { color: '#fff', fontSize: 12 },
      formatter: (params) => {
        // 无风险事件的国家只显示名称，不伪造 0 分卡片
        if (params.data == null) {
          return `${params.name}<br/><span style="color:#8b98a9">暂无风险事件</span>`
        }
        const d = params.data
        return [
          `<div style="font-weight:600;margin-bottom:4px">${d.nameZh || d.name}</div>`,
          `<div>事件数：${d.eventCount} 条</div>`,
          `<div>高危事件：${d.highCount} 条</div>`,
          `<div>最高严重度：${d.maxSeverity}</div>`,
        ].join('')
      },
    },
    series: [
      {
        type: 'map',
        map: MAP_NAME,
        // 自由缩放平移：滚轮缩放、拖拽平移（用户要能看清小国和重叠区域）
        roam: true,
        scaleLimit: { min: 1, max: 12 },
        // 撑满容器，避免默认缩放后四周留白
        layoutCenter: ['50%', '52%'],
        layoutSize: '104%',
        itemStyle: {
          areaColor: '#eef1f5',
          borderColor: '#ffffff',
          borderWidth: 0.6,
        },
        emphasis: {
          label: { show: false },
          itemStyle: { areaColor: '#ffd666' },
        },
        select: { disabled: true },
        data,
      },
    ],
  }
}

function render() {
  if (!chart) return
  chart.setOption(buildOption(), true)
}

/**
 * 按倍率缩放当前视图
 * <p>
 * 用 getOption 读实时 zoom 而不是自己维护计数：用户滚轮缩放过之后，
 * 自维护的计数会和实际视图脱节。
 */
function zoomBy(factor) {
  if (!chart) return
  const current = chart.getOption()?.series?.[0]?.zoom ?? 1
  const next = Math.min(MAX_ZOOM, Math.max(1, current * factor))
  chart.setOption({ series: [{ zoom: next }] })
}

/** 重置缩放与平移：整份 option 重建，比逐项还原 center/zoom 更可靠 */
function resetView() {
  render()
}

onMounted(async () => {
  chart = echarts.init(chartRef.value)
  chart.on('click', (params) => {
    // 只有真的有风险事件的国家才允许下钻。
    // echarts 对没有数据的区域也会触发 click（params.data 为 undefined），
    // 不挡住的话用户点一个空国家会看到一个空列表，像是功能坏了。
    const hit = props.countries.some((item) => item.countryCode === params.name)
    if (hit) emit('select-country', params.name)
  })
  // 容器尺寸变化（侧栏折叠 / 窗口缩放）时重算，echarts 不会自动跟随
  resizeObserver = new ResizeObserver(() => chart?.resize())
  resizeObserver.observe(chartRef.value)
  await ensureMapRegistered()
  render()
})

watch(() => props.countries, render, { deep: true })

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  chart?.dispose()
  chart = null
})
</script>

<style scoped>
.risk-map-wrap {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 480px;
}

.risk-map {
  width: 100%;
  height: 100%;
  min-height: 480px;
}

.map-tools {
  position: absolute;
  top: 10px;
  right: 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  z-index: 2;
}

.map-tools button {
  width: 26px;
  height: 26px;
  line-height: 1;
  border: 1px solid #dcdfe6;
  border-radius: 4px;
  background: rgba(255, 255, 255, 0.92);
  color: #606266;
  font-size: 14px;
  cursor: pointer;
  transition: all 0.15s;
}

.map-tools button:hover {
  border-color: #409eff;
  color: #409eff;
}

.map-tools button.is-reset {
  width: auto;
  padding: 0 6px;
  font-size: 12px;
}

.risk-map-empty {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #fff;
}
</style>
