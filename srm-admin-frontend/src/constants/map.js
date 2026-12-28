/**
 * 地缘风险地图常量 —— 底图瓦片、缩放参数、严重度色阶
 * <p>
 * 地图从 echarts geojson 换成了 Leaflet + 栅格瓦片底图，原因是 echarts 的国家轮廓
 * 数据量级（1:110m）根本做不到街道级，而地缘风险要看具体港口、海峡、边境，
 * 必须能一路放大到街道。
 */

/**
 * 底图瓦片源
 * <p>
 * ⚠️ 为什么不是高德：实测高德免费栅格端点（webrd / wprd / webst）**从 z=10 起只返回
 * 179 字节的空白占位图**（z=9 还有 9.7KB 真实内容），也就是最多只能当"省界级"底图用，
 * 根本到不了街道级。要拿到高层级瓦片必须走高德 JS API + 商用 key。
 * <p>
 * 另外实测：tile.openstreetmap.org / a.tile.openstreetmap.org 在目标网络 8s 超时，
 * 但老域名 tile.osm.org 正常（z=1~19 均有真实内容，12 张并发 1.05s）。
 * <p>
 * 生产部署建议换天地图（需在 tianditu.gov.cn 免费注册 tk，国内合规且有中文注记），
 * 直接用 VITE_MAP_TILE_PROVIDER=tianditu + VITE_TIANDITU_KEY 切换，不用改组件代码。
 */
const TILE_PROVIDERS = {
  /** OpenStreetMap —— 默认，无需 key，可放大到 19 级 */
  osm: {
    url: 'https://tile.osm.org/{z}/{x}/{y}.png',
    maxZoom: 19,
    attribution:
      '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">OpenStreetMap</a> contributors',
  },
  /** 天地图 —— 需 tk；vec_w 是底图，cva_w 是中文注记层，两层叠加才可读 */
  tianditu: {
    url: 'https://t{s}.tianditu.gov.cn/vec_w/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=vec&STYLE=default&TILEMATRIXSET=w&FORMAT=tiles&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}&tk={key}',
    labelUrl:
      'https://t{s}.tianditu.gov.cn/cva_w/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=cva&STYLE=default&TILEMATRIXSET=w&FORMAT=tiles&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}&tk={key}',
    subdomains: ['0', '1', '2', '3', '4', '5', '6', '7'],
    maxZoom: 18,
    attribution:
      '&copy; <a href="https://www.tianditu.gov.cn/" target="_blank" rel="noopener noreferrer">天地图</a>',
    key: import.meta.env.VITE_TIANDITU_KEY || '',
  },
}

const PROVIDER_NAME = import.meta.env.VITE_MAP_TILE_PROVIDER || 'osm'
const selected = TILE_PROVIDERS[PROVIDER_NAME] || TILE_PROVIDERS.osm

/** 当前生效的瓦片配置；url / labelUrl 里的 {key} 已替换成天地图密钥 */
export const MAP_TILE = {
  ...selected,
  url: selected.url.replace('{key}', selected.key || ''),
  labelUrl: selected.labelUrl?.replace('{key}', selected.key || ''),
  subdomains: selected.subdomains || 'abc',
}

/** 缩放范围：2 级可看到完整世界，上限由瓦片源决定（OSM 19 / 天地图 18） */
export const MAP_MIN_ZOOM = 2
export const MAP_MAX_ZOOM = MAP_TILE.maxZoom

/**
 * 滚轮灵敏度
 * <p>
 * Leaflet 默认 60（每滚动 60px 缩放一级）。用户反馈 echarts 版「一滑动就放很大」——
 * echarts 对每个 wheel 事件做固定倍率缩放，而触控板一次双指手势会连发几十个事件，
 * 直接顶到缩放上限。这里调到 120 让滚轮速率再减半，并配 zoomSnap/zoomDelta = 0.5，
 * 滚一格只走半级，能停在中间的任意层级。
 */
export const MAP_WHEEL_PX_PER_ZOOM_LEVEL = 120
export const MAP_ZOOM_SNAP = 0.5
export const MAP_ZOOM_DELTA = 0.5
export const MAP_WHEEL_DEBOUNCE_MS = 40

/**
 * 世界视图的取景范围（西南角、东北角）
 * <p>
 * 上界取 84 而不是 90：Web 墨卡托在极点附近会无限拉伸，把南极圈以外框进来
 * 会让整张图被裁掉大半高度。
 */
export const WORLD_BOUNDS = [
  [-58, -175],
  [84, 175],
]

/**
 * 严重度色阶 —— 地图填充、图例、事件流共用同一份，避免三处各写一套导致口径漂移
 * <p>
 * 阈值对齐后端 RiskIntelOverviewService 的 HIGH_THRESHOLD = 75 与 MEDIUM = 50。
 */
export const SEVERITY_BANDS = [
  { min: 85, color: '#c0392b', label: '极高', range: '85+' },
  { min: 75, color: '#e67e22', label: '高', range: '75-84' },
  { min: 65, color: '#f1c40f', label: '中高', range: '65-74' },
  { min: 50, color: '#5dade2', label: '中', range: '50-64' },
  { min: 0, color: '#aeb6bf', label: '低', range: '<50' },
]

/** 无风险事件的国家底色（与「低」区分开：低是有事件但不严重，这个是没数据） */
export const NO_DATA_COLOR = '#eef1f5'

/** 关注国家的描边色 */
export const WATCH_COLOR = '#ffb400'

/**
 * 严重度 → 色阶颜色
 * @param {number} severity 0-100；为空按 0 处理
 */
export function severityColor(severity) {
  const value = Number(severity) || 0
  return SEVERITY_BANDS.find((band) => value >= band.min)?.color || NO_DATA_COLOR
}

/**
 * 国家填充透明度随缩放衰减
 * <p>
 * 这是「既要看风险分布、又要看街道」的解法：全球视角（z ≤ 3）色块明显，
 * 放大到 z ≥ 10 时淡到几乎只剩描边，底图的街道、河流、建筑就露出来了。
 * 不分层直接固定透明度的话，要么全球视角看不清颜色，要么放大后整块颜色糊住底图。
 *
 * @param {number} zoom 当前缩放级别
 * @param {boolean} [watched] 是否关注国家：关注国始终保留最低可见度，避免放大后找不到
 */
export function countryFillOpacity(zoom, watched = false) {
  const base = Math.min(0.62, Math.max(0.05, 0.62 - (zoom - 3) * 0.075))
  return watched ? Math.max(base, 0.18) : base
}

/**
 * 无风险事件国家的底色透明度
 * <p>
 * 必须比有数据的国家衰减得更快、更早归零：这类国家占地图绝大多数，
 * 放大到城市级如果还留着一层灰，整张底图就被糊住了 —— 此时它们的唯一作用是
 * 「全球视角下告诉你这里没事件」，放大之后这个信息已经不需要了。
 */
export function noDataFillOpacity(zoom) {
  return Math.max(0, 0.22 - (zoom - 4) * 0.055)
}
