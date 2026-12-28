<template>
  <div class="risk-map-wrap">
    <div ref="mapRef" class="risk-map" />
    <!-- 缩放控件：Roll 滚轮/双击/拖拽都能操作，这里给个明确入口，另提供一键回到全球视图 -->
    <div v-if="hasData" class="map-tools">
      <button type="button" title="放大" @click="zoomBy(1)">+</button>
      <button type="button" title="缩小" @click="zoomBy(-1)">−</button>
      <button type="button" class="is-reset" title="回到全球视图" @click="resetView">重置</button>
    </div>
    <!-- 无数据时不渲染彩色地图：空地图会被误读成「全球无风险」 -->
    <div v-if="!hasData" class="risk-map-empty">
      <el-empty :image-size="72" description="当前窗口内暂无带国家信息的地缘风险事件" />
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import L from 'leaflet'
import 'leaflet/dist/leaflet.css'
import {
  MAP_MAX_ZOOM,
  MAP_MIN_ZOOM,
  MAP_TILE,
  MAP_WHEEL_DEBOUNCE_MS,
  MAP_WHEEL_PX_PER_ZOOM_LEVEL,
  MAP_ZOOM_DELTA,
  MAP_ZOOM_SNAP,
  NO_DATA_COLOR,
  WATCH_COLOR,
  WORLD_BOUNDS,
  countryFillOpacity,
  noDataFillOpacity,
  severityColor,
} from '@/constants/map'

/**
 * 地缘风险世界地图 —— Leaflet + 高德栅格底图 + 国家 GeoJSON 半透明叠加
 * <p>
 * 为什么从 echarts 换过来：echarts 的 `roam` 对每个 wheel 事件做固定倍率缩放，
 * 触控板一次双指手势连发几十个事件直接顶到缩放上限（用户反馈「一滑动就放很大」）；
 * 而且它的国家轮廓是 1:110m 数据，最多只能画出粗糙国界，
 * 无法满足「看清港口、海峡、边境」的需求。
 * <p>
 * 现在的分层：底图是真正的地图瓦片（可一路放大到 z=18 街道级），
 * 上面盖一层按严重度着色的国家多边形，且**多边形随缩放淡出** ——
 * 全球视角看风险分布，放大后色块退成描边、露出街道。
 * <p>
 * ⚠️ 已知坐标系偏差：高德瓦片是 GCJ-02，叠加的 GeoJSON 是 WGS-84，
 * 两者在中国境内有约 100–600m 的偏移。当前不校正 —— 偏移只在沿边境放大到 z≥15
 * 时肉眼可见，且本功能展示的是国家级聚合，不涉及精确国界。
 * 若将来需要精确对位，在此处对 GeoJSON 做 WGS-84 → GCJ-02 重投影即可。
 */

const props = defineProps({
  /** 后端 riskIntel.countries：[{ countryCode, nameZh, eventCount, highCount, maxSeverity }] */
  countries: { type: Array, default: () => [] },
  /** 用户关注的国家 ISO2 列表，用于金色描边高亮 */
  watchCodes: { type: Array, default: () => [] },
})

const emit = defineEmits(['select-country'])

const mapRef = ref(null)
const hasData = computed(() => props.countries.length > 0)

/** Leaflet 实例与图层句柄：刻意不放 ref，避免被 Vue 做成响应式代理后 Leaflet 内部状态错乱 */
let map = null
let geoLayer = null
let worldGeoJson = null
let resizeObserver = null

/** ISO2 → 风险数据，供着色与 tooltip 使用 */
let countryIndex = new Map()
let watchSet = new Set()

/**
 * 当前数据签名：轮询每 60s 会重建一次 countries 数组，
 * 内容没变时不必重建图层（避免无谓的 DOM 抖动）。
 */
function dataSignature(list) {
  return list
    .map((c) => `${c.countryCode}:${c.maxSeverity}:${c.eventCount}:${c.highCount}`)
    .sort()
    .join('|')
}
let appliedSignature = ''

/**
 * geojson 只加载一次。
 * 动态 import 让 1.8MB 的地图数据单独成 chunk，不拖慢工作台首屏。
 */
let worldReadyPromise = null
function ensureWorldLoaded() {
  if (!worldReadyPromise) {
    worldReadyPromise = import('@/assets/map/world.json').then((mod) => {
      worldGeoJson = mod.default || mod
      return worldGeoJson
    })
  }
  return worldReadyPromise
}

/** 单个国家的填充样式：色阶 + 随缩放衰减的透明度 + 关注国金色描边 */
function styleOf(feature) {
  const iso2 = feature?.properties?.name
  const country = countryIndex.get(iso2)
  const watched = watchSet.has(iso2)
  const zoom = map ? map.getZoom() : MAP_MIN_ZOOM

  return {
    // 没有风险事件的国家保持中性底色，不能上色阶（否则会被读成「有风险」），
    // 且比有色块的国家更早淡出，免得放大到城市级时一层灰糊住底图
    fillColor: country ? severityColor(country.maxSeverity) : NO_DATA_COLOR,
    fillOpacity: country ? countryFillOpacity(zoom, watched) : noDataFillOpacity(zoom),
    // 关注国给一条始终可见的金色粗描边，缩放淡出时也能定位
    color: watched ? WATCH_COLOR : '#ffffff',
    weight: watched ? 2.4 : 0.6,
    opacity: watched ? 1 : 0.85,
  }
}

/** 重新着色全部要素（不重建图层，缩放/平移状态不受影响） */
function restyle() {
  if (geoLayer) {
    geoLayer.setStyle(styleOf)
  }
}

/** tooltip 内容：有风险数据给明细，没有就只说「暂无」 */
function tooltipOf(feature) {
  const iso2 = feature?.properties?.name
  const country = countryIndex.get(iso2)
  const label = country?.nameZh || feature?.properties?.nameEn || iso2
  if (!country) {
    return `<div style="font-weight:600">${label}</div><span style="color:#8b98a9">暂无风险事件</span>`
  }
  return [
    `<div style="font-weight:600;margin-bottom:4px">${label}</div>`,
    `<div>事件数：${country.eventCount} 条</div>`,
    `<div>高危事件：${country.highCount} 条</div>`,
    `<div>最高严重度：${country.maxSeverity}</div>`,
  ].join('')
}

/**
 * 重建国家图层
 * <p>
 * 数据变化时整层重建而不是原地改：tooltip 内容在 bindTooltip 时就被固化了，
 * 只 setStyle 会让色块更新而 tooltip 仍是旧数字。
 * 注意重建的是「图层」不是「地图」—— 用户的缩放与平移状态挂在 map 上，不受影响
 * （旧 echarts 实现每次轮询 setOption(option, true) 会把视图弹回全球，这是当时的 bug）。
 */
function rebuildCountries() {
  if (!map || !worldGeoJson) return
  if (geoLayer) {
    geoLayer.remove()
    geoLayer = null
  }
  if (!props.countries.length) return

  geoLayer = L.geoJSON(worldGeoJson, {
    style: styleOf,
    onEachFeature: (feature, layer) => {
      layer.bindTooltip(() => tooltipOf(feature), { sticky: true, direction: 'top', opacity: 0.95 })
      layer.on('click', () => {
        const iso2 = feature?.properties?.name
        // 只有真的有风险事件的国家才允许下钻。
        // 不挡的话用户点一个空国家会看到一个空列表，像是功能坏了。
        if (countryIndex.has(iso2)) {
          emit('select-country', iso2)
        }
      })
      layer.on('mouseover', () => layer.setStyle({ weight: watchSet.has(feature?.properties?.name) ? 2.8 : 1.6 }))
      layer.on('mouseout', () => geoLayer?.resetStyle(layer))
    },
  }).addTo(map)
}

/** countries / watchCodes → 索引与样式，数据没变就跳过 */
function syncCountries() {
  countryIndex = new Map(props.countries.map((c) => [c.countryCode, c]))
  watchSet = new Set(props.watchCodes || [])
  const signature = `${dataSignature(props.countries)}#${[...watchSet].sort().join(',')}`
  if (signature === appliedSignature) return
  appliedSignature = signature
  rebuildCountries()
}

/**
 * 缩放指定级数（+ / − 按钮用）
 * <p>
 * 必须传 `animate: false`：Leaflet 的 setZoom 默认带 250ms 过渡动画，
 * 动画期间 `getZoom()` 仍返回旧层级、且 `_tryAnimatedZoom` 会直接丢弃新请求 ——
 * 连点按钮时除第一次外全部被吞掉（实测连点 40 次只前进 1 级）。
 * 关掉动画后 zoom 立即生效，连续点击才能正常累加。
 */
function zoomBy(steps) {
  if (!map) return
  const next = Math.max(MAP_MIN_ZOOM, Math.min(MAP_MAX_ZOOM, map.getZoom() + steps))
  map.setZoom(next, { animate: false })
}

/** 回到全球视图 */
function resetView() {
  if (!map) return
  map.fitBounds(WORLD_BOUNDS, { animate: true })
}

onMounted(async () => {
  map = L.map(mapRef.value, {
    // 自绘缩放按钮，关掉 Leaflet 默认控件免得两套按钮打架
    zoomControl: false,
    attributionControl: true,
    scrollWheelZoom: true,
    wheelDebounceTime: MAP_WHEEL_DEBOUNCE_MS,
    wheelPxPerZoomLevel: MAP_WHEEL_PX_PER_ZOOM_LEVEL,
    zoomSnap: MAP_ZOOM_SNAP,
    zoomDelta: MAP_ZOOM_DELTA,
    minZoom: MAP_MIN_ZOOM,
    maxZoom: MAP_MAX_ZOOM,
    // 跨 180° 经线平移时横向环绕，不出现大片灰边
    worldCopyJump: true,
  })

  L.tileLayer(MAP_TILE.url, {
    subdomains: MAP_TILE.subdomains,
    minZoom: MAP_MIN_ZOOM,
    maxZoom: MAP_MAX_ZOOM,
    attribution: MAP_TILE.attribution,
  }).addTo(map)

  // 天地图的中文注记是独立图层（cva_w），不叠加的话底图只有色块没有地名
  if (MAP_TILE.labelUrl) {
    L.tileLayer(MAP_TILE.labelUrl, {
      subdomains: MAP_TILE.subdomains,
      minZoom: MAP_MIN_ZOOM,
      maxZoom: MAP_MAX_ZOOM,
    }).addTo(map)
  }

  map.fitBounds(WORLD_BOUNDS)

  // 缩放后重算填充透明度：全球视角色块明显，放大后淡出让底图街道透出来
  map.on('zoomend', restyle)

  await ensureWorldLoaded()
  syncCountries()

  // 容器尺寸变化（侧栏折叠 / 窗口缩放 / 展开全屏）时必须调 invalidateSize，
  // 否则 Leaflet 仍按旧尺寸铺瓦片，会出现灰块
  resizeObserver = new ResizeObserver(() => map?.invalidateSize())
  resizeObserver.observe(mapRef.value)
})

// countries 是父组件每次轮询重建的新数组，按内容签名判断是否真的变了
watch(() => props.countries, syncCountries)
watch(() => props.watchCodes, syncCountries)

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  resizeObserver = null
  map?.remove()
  map = null
  geoLayer = null
})
</script>

<style scoped>
.risk-map-wrap {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 560px;
}

.risk-map {
  width: 100%;
  height: 100%;
  min-height: 560px;
  background: #eef1f5;
}

.map-tools {
  position: absolute;
  top: 10px;
  right: 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  z-index: 500; /* 高于 Leaflet 图层面板（400），低于其控件层 */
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
  z-index: 600;
}
</style>
