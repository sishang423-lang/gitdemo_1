package com.hmdp.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.entity.Voucher;
import com.hmdp.mapper.VoucherMapper;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.SECKILL_STOCK_KEY;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class VoucherServiceImpl extends ServiceImpl<VoucherMapper, Voucher> implements IVoucherService {

    private static final org.slf4j.Logger logger =
            org.slf4j.LoggerFactory.getLogger(VoucherServiceImpl.class);

    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryVoucherOfShop(Long shopId) {
        List<Voucher> vouchers = getBaseMapper().queryVoucherOfShop(shopId);
        return Result.ok(vouchers);
    }

    @Override
    @Transactional
    public void addSeckillVoucher(Voucher voucher) {
        // 1. 保存优惠券基本信息 → tb_voucher
        save(voucher);

        // 2. 保存秒杀信息（库存、起止时间）→ tb_seckill_voucher
        SeckillVoucher seckillVoucher = new SeckillVoucher();
        seckillVoucher.setVoucherId(voucher.getId());
        seckillVoucher.setStock(voucher.getStock());
        seckillVoucher.setBeginTime(voucher.getBeginTime());
        seckillVoucher.setEndTime(voucher.getEndTime());
        seckillVoucherService.save(seckillVoucher);

        // 3. ★ 库存预热到 Redis（秒杀时 Lua 脚本直接扣这里，不走 MySQL）
        preWarmStockToRedis(voucher.getId(), voucher.getStock(), voucher.getEndTime());
    }

    /**
     * 库存预热到 Redis。
     * TTL = 秒杀结束时间 - 当前时间 + 1 小时缓冲（防止时钟漂移）
     */
    private void preWarmStockToRedis(Long voucherId, Integer stock, LocalDateTime endTime) {
        if (stock == null || stock <= 0 || endTime == null) {
            logger.warn("[秒杀预热] 参数无效 voucherId={} stock={} endTime={}", voucherId, stock, endTime);
            return;
        }

        String stockKey = SECKILL_STOCK_KEY + voucherId;
        long ttlSeconds = ChronoUnit.SECONDS.between(LocalDateTime.now(), endTime);

        // 如果秒杀结束时间已过，不预热
        if (ttlSeconds <= 0) {
            logger.warn("[秒杀预热] 结束时间已过 voucherId={} endTime={}", voucherId, endTime);
            return;
        }

        // TTL = 活动时长 + 1 小时缓冲（用户可能在最后 1 秒下单，给异步写库留时间）
        long ttlWithBuffer = ttlSeconds + 3600;

        try {
            stringRedisTemplate.opsForValue()
                    .set(stockKey, stock.toString(), ttlWithBuffer, TimeUnit.SECONDS);
            logger.info("[秒杀预热] 成功 voucherId={} stock={} ttl={}s", voucherId, stock, ttlWithBuffer);
        } catch (Exception e) {
            // Redis 不可用时不回滚 MySQL（券已创建，可后续手动预热或首次查询时预热）
            logger.error("[秒杀预热] Redis 写入失败 voucherId={}，需手动预热", voucherId, e);
        }
    }
}
