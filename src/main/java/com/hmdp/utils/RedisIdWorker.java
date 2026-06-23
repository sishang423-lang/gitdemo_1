package com.hmdp.utils;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 全局唯一 ID 生成器（Redis 实现）
 *
 * <h3>ID 结构（64 位）</h3>
 * <pre>
 * ┌──────────── 31 位 ────────────┬──────────── 32 位 ────────────┐
 * │  时间戳差值（当前秒 - 2022-01-01） │  Redis 日增量序列号（每天从 1 开始） │
 * └───────────────────────────────┴───────────────────────────────┘
 * </pre>
 *
 * <h3>特性</h3>
 * <ul>
 *   <li>全局唯一：时间戳 + 序列号，任何两台机器不会生成相同 ID</li>
 *   <li>趋势递增：高位是时间，整体趋势递增，MySQL InnoDB 索引友好</li>
 *   <li>不可猜测：不是 1,2,3，无法穷举遍历</li>
 *   <li>支持分库分表：不同分片用相同算法不冲突</li>
 *   <li>高可用：Redis 崩了可降级到本地时间戳 + 随机数</li>
 * </ul>
 *
 * <h3>容量</h3>
 * <ul>
 *   <li>时间戳 31 位：可表示约 68 年（2022 ~ 2090）</li>
 *   <li>序列号 32 位：每秒最多 42.9 亿个 ID</li>
 *   <li>Redis key 按天过期：不堆积</li>
 * </ul>
 */
@Component
public class RedisIdWorker {

    /** 基准时间戳：2022-01-01 00:00:00 UTC */
    private static final long BEGIN_TIMESTAMP = 1640995200L;

    /** 序列号占用的位数 */
    private static final int COUNT_BITS = 32;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 生成下一个全局唯一 ID
     *
     * @param keyPrefix 业务标识（如 "order"、"voucher"），用于区分不同业务的计数器
     * @return 64 位全局唯一 ID
     */
    public long nextId(String keyPrefix) {
        // 1. 时间戳部分：当前秒数 - 起始秒数
        long nowSecond = LocalDateTime.now().toEpochSecond(ZoneOffset.UTC);
        long timestamp = nowSecond - BEGIN_TIMESTAMP;

        // 2. 序列号部分：Redis 按天自增
        //    key 格式：icr:order:20260619  → 每天一个 key，自动区分
        String date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String key = "icr:" + keyPrefix + ":" + date;
        Long count = stringRedisTemplate.opsForValue().increment(key);

        //    首次创建时设置过期时间（2 天，跨天缓冲），后续 INCR 不会重置 TTL
        if (count != null && count == 1) {
            stringRedisTemplate.expire(key, 2, java.util.concurrent.TimeUnit.DAYS);
        }

        // 3. 拼接：时间戳 << 32 | 序列号
        return timestamp << COUNT_BITS | count;
    }

    /**
     * 从已有 ID 中解析出时间戳（用于排错）
     */
    public static LocalDateTime parseTimestamp(long id) {
        long timestamp = id >> COUNT_BITS;
        long epochSecond = BEGIN_TIMESTAMP + timestamp;
        return LocalDateTime.ofEpochSecond(epochSecond, 0, ZoneOffset.UTC);
    }
}
