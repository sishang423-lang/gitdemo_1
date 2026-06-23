package com.hmdp.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.hmdp.handler.VoucherOrderHandler;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;

/**
 * 秒杀下单服务
 *
 * <h3>秒杀流程</h3>
 * <pre>
 * 用户点击抢购
 *   → Lua 脚本原子执行：判库存 + 判重复 + 扣库存 + 标记用户
 *   → 成功 → 生成全局唯一 ID → 创建订单 → 返回
 *   → 失败 → 返回具体原因（库存不足 / 已抢过）
 * </pre>
 */
@Service
public class VoucherOrderServiceImpl
        extends ServiceImpl<VoucherOrderMapper, VoucherOrder>
        implements IVoucherOrderService {

    private static final org.slf4j.Logger logger =
            org.slf4j.LoggerFactory.getLogger(VoucherOrderServiceImpl.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Resource
    private RedisIdWorker redisIdWorker;

    @Resource
    private VoucherOrderHandler voucherOrderHandler;

    /** 秒杀 Lua 脚本（从 classpath 加载） */
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;

    static {
        SECKILL_SCRIPT = new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }

    @Override
    public Result seckillVoucher(Long voucherId) {
        // ========== 1. 基础校验 ==========

        // 1.1 用户必须登录
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("请先登录");
        }
        Long userId = user.getId();

        // 1.2 秒杀券必须存在且在有效期内
        SeckillVoucher seckillVoucher = seckillVoucherService.getById(voucherId);
        if (seckillVoucher == null) {
            return Result.fail("秒杀券不存在");
        }
        LocalDateTime now = LocalDateTime.now();
        if (now.isBefore(seckillVoucher.getBeginTime())) {
            return Result.fail("秒杀尚未开始");
        }
        if (now.isAfter(seckillVoucher.getEndTime())) {
            return Result.fail("秒杀已结束");
        }

        // 1.3 库存验证（Redis 里都没有的话，说明预热失败，降级查 MySQL）
        String stockKey = SECKILL_STOCK_KEY + voucherId;
        String stockStr = stringRedisTemplate.opsForValue().get(stockKey);
        if (stockStr == null) {
            // 降级：从 MySQL 加载库存到 Redis
            logger.warn("[秒杀] 库存未预热 voucherId={}，降级加载", voucherId);
            Integer dbStock = seckillVoucher.getStock();
            if (dbStock == null || dbStock <= 0) {
                return Result.fail("库存不足");
            }
            stringRedisTemplate.opsForValue()
                    .set(stockKey, dbStock.toString(), 24, TimeUnit.HOURS);
        }

        // ========== 2. 执行 Lua 脚本（原子操作） ==========

        String orderKey = SECKILL_ORDER_KEY + voucherId;
        Long result = stringRedisTemplate.execute(
                SECKILL_SCRIPT,
                java.util.Arrays.asList(stockKey, orderKey),  // KEYS[1], KEYS[2]
                userId.toString()                               // ARGV[1]
        );

        // ========== 3. 处理返回结果 ==========

        if (result == null) {
            logger.error("[秒杀] Lua 脚本返回 null voucherId={} userId={}", voucherId, userId);
            return Result.fail("系统繁忙，请稍后再试");
        }

        int r = result.intValue();
        switch (r) {
            case 0:
                // 成功 → 生成订单 → 投递到队列 → 立即返回
                long orderId = redisIdWorker.nextId("order");
                VoucherOrder order = new VoucherOrder();
                order.setId(orderId);
                order.setUserId(userId);
                order.setVoucherId(voucherId);
                order.setPayType(1);
                order.setStatus(1);
                order.setCreateTime(now);

                // ★ 异步投递：不阻塞用户，后端消费者慢慢写 MySQL
                boolean submitted = voucherOrderHandler.submit(order);
                if (!submitted) {
                    // 队列满了 → 降级为同步写入
                    logger.warn("[秒杀] 队列满，降级同步写入 orderId={}", orderId);
                    save(order);
                }

                logger.info("[秒杀] 下单成功 orderId={} voucherId={} userId={}",
                        orderId, voucherId, userId);
                return Result.ok(orderId);

            case 1:
                return Result.fail("库存不足");

            case 2:
                return Result.fail("您已经抢过该优惠券");

            default:
                logger.error("[秒杀] Lua 脚本未知返回值 {} voucherId={}", r, voucherId);
                return Result.fail("系统繁忙");
        }
    }
}
