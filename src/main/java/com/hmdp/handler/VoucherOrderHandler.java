package com.hmdp.handler;

import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.SeckillVoucherMapper;
import com.hmdp.mapper.VoucherOrderMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.util.concurrent.*;

/**
 * 秒杀订单异步处理器（消费者）
 *
 * <h3>架构</h3>
 * <pre>
 * 用户请求 → Lua 原子扣库存 → 订单扔进阻塞队列 → 立即返回"抢到了"
 *                                        │
 *                                        ▼
 *                              本 Handler 异步消费
 *                              写 MySQL tb_voucher_order
 *                              扣 tb_seckill_voucher.stock
 * </pre>
 *
 * <h3>降级</h3>
 * 生产环境用 RocketMQ / Kafka 替代 BlockingQueue，
 * 保证进程重启不丢消息。
 */
@Slf4j
@Component
public class VoucherOrderHandler {

    /** 订单缓冲队列（生产换 RocketMQ） */
    private final BlockingQueue<VoucherOrder> orderQueue = new LinkedBlockingQueue<>(10000);

    /** 消费者线程池 */
    private final ExecutorService consumerPool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "voucher-order-consumer");
        t.setDaemon(true);
        return t;
    });

    @Resource
    private VoucherOrderMapper voucherOrderMapper;

    @Resource
    private SeckillVoucherMapper seckillVoucherMapper;

    // ======================== 生产者 API ========================

    /**
     * 投递订单到队列（Lua 成功后调用，立即返回，不阻塞用户）
     * @return true 投递成功，false 队列满
     */
    public boolean submit(VoucherOrder order) {
        boolean offered = orderQueue.offer(order);
        if (!offered) {
            log.error("[秒杀异步] 队列已满，订单丢弃 orderId={}", order.getId());
        }
        return offered;
    }

    /** 当前队列积压量（监控用） */
    public int pendingCount() {
        return orderQueue.size();
    }

    // ======================== 消费者逻辑 ========================

    @PostConstruct
    public void start() {
        log.info("[秒杀异步] 消费者启动");
        consumerPool.submit(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    // 阻塞等待订单
                    VoucherOrder order = orderQueue.take();

                    // 写 MySQL
                    voucherOrderMapper.insert(order);
                    log.debug("[秒杀异步] 订单落库成功 orderId={}", order.getId());

                    // 扣 MySQL 库存（最终一致性）
                    seckillVoucherMapper.updateStock(order.getVoucherId());

                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    // 落库失败 → 记录日志 + 人工介入（生产配死信队列）
                    log.error("[秒杀异步] 落库失败，需人工处理", e);
                }
            }
        });
    }

    @PreDestroy
    public void stop() {
        log.info("[秒杀异步] 消费者关闭，队列剩余 {} 条", orderQueue.size());
        consumerPool.shutdownNow();
    }
}
