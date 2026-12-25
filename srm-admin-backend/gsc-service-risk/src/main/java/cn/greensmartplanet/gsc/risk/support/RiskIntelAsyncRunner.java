package cn.greensmartplanet.gsc.risk.support;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 异步任务执行器 —— 把任务交给框架统一线程池后台执行
 * <p>
 * 存在意义：{@code @Async} 依赖 Spring AOP 代理生效，<b>同类内 this.xxx() 自调用会绕过代理、
 * 静默退化成同步执行</b>（CLAUDE.md §7.0 第 1 个坑）。把 {@code @Async} 方法放在独立 Bean 上，
 * 调用方经代理调用才真正异步。
 * <p>
 * 典型场景：手动触发地缘情报采集。OpenSanctions 全量 CSV 约 70MB、OFAC 约 6MB，
 * 同步执行会打穿网关 response-timeout；异步后接口立即返回，采集在后台跑。
 * <p>
 * 线程池由框架 {@code AsyncExecutorConfig} 提供的 {@code gscAsyncExecutor} 统一管理，
 * 本类不自建线程池（CLAUDE.md §7.0 第 3 个坑）。
 *
 * @author gsc
 */
@Slf4j
@Component
public class RiskIntelAsyncRunner {

    /**
     * 后台执行任务（经 Spring 代理，@Async 生效）
     * <p>
     * 本方法不捕获异常：异常语义由传入的 Runnable 自行兜住并留痕，
     * 避免在此处吞掉堆栈后调用方无法判断失败原因。
     *
     * @param task 待执行任务
     */
    @Async
    public void run(Runnable task) {
        task.run();
    }
}
