import { onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * 工作台数据轮询 —— 60 秒一轮，页面不可见时自动暂停
 * <p>
 * 为什么是 60 秒：风险数据源的采集周期最快 15 分钟（GDELT/GDACS），前端刷新得再快
 * 也只是重复读同一批数据。60 秒已经比数据新鲜度快 15 倍，足够"实时监控"的观感。
 * <p>
 * 为什么页面隐藏时跳过而不是 clearInterval：切走再切回时不需要重建定时器，
 * 也就不会出现「刚切回来立刻又刷一次」的抖动；跳过一次，下一轮自然跟上。
 *
 * @param {Function} task 每轮要执行的任务（通常是重新拉数据）
 * @param {number} intervalMs 轮询间隔，默认 60000
 * @returns {{ live: import('vue').Ref<boolean>, start: Function, stop: Function, trigger: Function }}
 */
export function useDashboardPolling(task, intervalMs = 60000) {
  const live = ref(false)
  let timer = null

  /** 页面可见才真正执行；隐藏时跳过这一轮，也不弹任何提示 */
  async function tick() {
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') {
      return
    }
    try {
      await task()
    } catch {
      // 轮询失败静默：错误由 axios 拦截器统一提示，下一轮自然重试
    }
  }

  function start() {
    if (timer) return
    live.value = true
    timer = setInterval(tick, intervalMs)
  }

  function stop() {
    if (!timer) return
    clearInterval(timer)
    timer = null
    live.value = false
  }

  /** 手动触发一次（切换时间窗口时用，不必等下一轮） */
  function trigger() {
    return tick()
  }

  /** 页面回到前台时立刻补一次，避免用户看到的还是切走前的旧数据 */
  function onVisibilityChange() {
    if (document.visibilityState === 'visible') tick()
  }

  onMounted(() => {
    start()
    document.addEventListener('visibilitychange', onVisibilityChange)
  })

  // 组件卸载必须清定时器，否则路由切走后仍在后台打接口
  onBeforeUnmount(() => {
    stop()
    document.removeEventListener('visibilitychange', onVisibilityChange)
  })

  return { live, start, stop, trigger }
}
