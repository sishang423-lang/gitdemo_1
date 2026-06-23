package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.hmdp.utils.RedisData;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.data.geo.*;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.*;

/**
 * 商铺服务 — 企业级缓存方案（逻辑过期 + 互斥锁双模）
 *
 * <h3>设计原则</h3>
 * <pre>
 * 1. 热点数据用【逻辑过期】：用户永远不等待（返回旧数据 + 后台异步刷新）
 * 2. 首次加载用【互斥锁】：防缓存击穿（只有一个线程查 DB）
 * 3. 空值缓存防穿透：不存在的数据也缓存，TTL 2 分钟
 * 4. 物理 TTL 兜底：24 小时后 Redis 清理冷数据，防内存溢出
 * 5. 读写分离：更新先写 DB 再删缓存（Cache Aside），下次查时重建
 * </pre>
 *
 * <h3>Redis 数据结构</h3>
 * <pre>
 * cache:shop:{id} = {
 *     "expireTime": "2026-06-17T15:30:00",  ← 逻辑过期时间
 *     "data": { "id":1, "name":"海底捞", ... }
 * }
 * TTL: 24h（物理兜底，逻辑过期时间在 JSON 里）
 * </pre>
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    private static final org.slf4j.Logger logger =
            org.slf4j.LoggerFactory.getLogger(ShopServiceImpl.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    // ======================== 线程池 ========================

    /** 后台重建线程池：有界队列 + CallerRunsPolicy 防 OOM */
    private static final ExecutorService CACHE_REBUILD_POOL =
            new ThreadPoolExecutor(
                    2,                              // 核心线程
                    5,                              // 最大线程
                    60L, TimeUnit.SECONDS,          // 空闲回收
                    new LinkedBlockingQueue<>(100), // 有界队列
                    new ThreadFactory() {
                        private final AtomicInteger n = new AtomicInteger(1);
                        @Override
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "cache-rebuild-" + n.getAndIncrement());
                            t.setDaemon(true);       // 守护线程，不阻止 JVM 退出
                            t.setUncaughtExceptionHandler((th, ex) ->
                                    logger.error("[缓存重建] 线程异常 pool={}", th.getName(), ex));
                            return t;
                        }
                    },
                    new ThreadPoolExecutor.CallerRunsPolicy()
            );

    // ======================== 分布式锁 Lua 脚本 ========================

    /** 释放锁 Lua 脚本：原子执行 GET + DEL，只释放自己的锁 */
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;
    static {
        UNLOCK_SCRIPT = new DefaultRedisScript<>(
                "if redis.call('GET', KEYS[1]) == ARGV[1] then " +
                "   return redis.call('DEL', KEYS[1]) " +
                "else " +
                "   return 0 " +
                "end",
                Long.class
        );
    }


    // ════════════════════════════════════════════════════════════════
    // 查询商铺（主入口）
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result queryById(Long id) {
        if (id == null) {
            return Result.fail("店铺id不能为空");
        }

        String cacheKey = CACHE_SHOP_KEY + id;

        // 1. 查 Redis
        String redisJson;
        try {
            redisJson = stringRedisTemplate.opsForValue().get(cacheKey);
        } catch (Exception e) {
            // Redis 挂了 → 降级到 MySQL（牺牲性能保证可用）
            logger.error("[缓存] Redis 查询异常 key={}", cacheKey, e);
            return fallbackToDb(id);
        }

        // 2. key 不存在 → 互斥锁首次加载
        if (StrUtil.isBlank(redisJson)) {
            return loadWithMutex(id);
        }

        // 3. 解析 RedisData 包装
        RedisData redisData = JSONUtil.toBean(redisJson, RedisData.class);
        LocalDateTime expireTime = redisData.getExpireTime();

        // 3.1 空值标记（防穿透）→ expireTime 为 null 或 data 为 null
        if (expireTime == null || redisData.getData() == null) {
            return Result.fail("店铺不存在");
        }

        Shop shop = JSONUtil.toBean((JSONObject) redisData.getData(), Shop.class);

        // 4. 未逻辑过期 → 直接返回
        if (expireTime.isAfter(LocalDateTime.now())) {
            return Result.ok(shop);
        }

        // 5. 逻辑过期 → 返回旧数据 + 异步刷新
        logger.info("[缓存] 逻辑过期 触发异步重建 shopId={}", id);
        CACHE_REBUILD_POOL.submit(() -> rebuildCache(id));

        return Result.ok(shop);
    }


    // ════════════════════════════════════════════════════════════════
    // 互斥锁首次加载（缓存 key 完全不存在时）
    // ════════════════════════════════════════════════════════════════
    private Result loadWithMutex(Long id) {
        String cacheKey = CACHE_SHOP_KEY + id;
        String lockKey  = LOCK_SHOP_KEY + id;
        String lockValue = threadId();

        // 抢锁
        if (!tryLock(lockKey, lockValue, LOCK_SHOP_TTL, TimeUnit.SECONDS)) {
            try { Thread.sleep(50); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Result.fail("系统繁忙，请稍后再试");
            }
            return queryById(id);  // 递归重试
        }

        try {
            // 双重检查
            String redisJson = stringRedisTemplate.opsForValue().get(cacheKey);
            if (StrUtil.isNotBlank(redisJson)) {
                RedisData rd = JSONUtil.toBean(redisJson, RedisData.class);
                if (rd.getData() != null) {
                    return Result.ok(JSONUtil.toBean((JSONObject) rd.getData(), Shop.class));
                }
                return Result.fail("店铺不存在");
            }

            // 查数据库
            Shop shop = getById(id);
            if (shop == null) {
                // 缓存空值防穿透：存 expireTime=null 标记不存在
                cacheNullValue(id);
                return Result.fail("店铺不存在");
            }

            // 写缓存（逻辑过期）
            cacheShop(shop);
            return Result.ok(shop);

        } finally {
            releaseLock(lockKey, lockValue);
        }
    }

    // ════════════════════════════════════════════════════════════════
    // 异步重建缓存（由线程池调用，可选供外部定时任务调用）
    // ════════════════════════════════════════════════════════════════
    /**
     * 重建指定店铺的缓存。公开方法，可被定时任务调用以预热热门数据。
     */
    public void rebuildCache(Long id) {
        String lockKey  = LOCK_SHOP_KEY + id;
        String lockValue = threadId();

        // 同一个 key 同时只允许一个线程重建
        if (!tryLock(lockKey, lockValue, LOCK_SHOP_TTL, TimeUnit.SECONDS)) {
            return;
        }
        try {
            Shop shop = getById(id);
            if (shop != null) {
                cacheShop(shop);
                logger.debug("[缓存] 异步重建完成 shopId={}", id);
            }
        } catch (Exception e) {
            logger.error("[缓存] 重建异常 shopId={}", id, e);
        } finally {
            releaseLock(lockKey, lockValue);
        }
    }


    // ════════════════════════════════════════════════════════════════
    // 更新商铺（Cache Aside：先写 DB 再删缓存）
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result update(Shop shop) {
        Long id = shop.getId();
        if (id == null) {
            return Result.fail("店铺id不能为空");
        }

        // 1. 先更新数据库
        boolean updated = updateById(shop);
        if (!updated) {
            return Result.fail("更新失败");
        }

        // 2. 删除缓存 + 删旧 GEO 坐标
        try {
            stringRedisTemplate.delete(CACHE_SHOP_KEY + id);
            // 如果坐标变了，删旧 GEO 坐标（下次缓存预热时会重新 GEOADD 新坐标）
            if (shop.getX() != null && shop.getY() != null) {
                stringRedisTemplate.opsForGeo()
                        .remove(SHOP_GEO_KEY + shop.getTypeId(), shop.getId().toString());
            }
            logger.info("[缓存] 删除成功 shopId={}", id);
        } catch (Exception e) {
            logger.error("[缓存] 删除失败 shopId={}", id, e);
        }

        return Result.ok();
    }

    @Override
/**
 * 按地理位置搜索附近商铺
 * @param typeId  商铺类型（美食=1，奶茶=2...）
 * @param x       用户当前经度
 * @param y       用户当前纬度
 * @param radius  搜索半径（km），默认 5
 */
    public Result queryShopByGeo(Long typeId, Double x, Double y, Integer radius) {
        String geoKey = SHOP_GEO_KEY + typeId;

        // 1. GEOSEARCH shop:geo:1 FROMLONLAT 120.15 30.31 BYRADIUS 5 km WITHDIST
        GeoResults<RedisGeoCommands.GeoLocation<String>> results;
        try {
            results = stringRedisTemplate.opsForGeo()
                    .radius(geoKey,
                            new Circle(new Point(x, y), new Distance(radius, Metrics.KILOMETERS)),
                            RedisGeoCommands.GeoRadiusCommandArgs
                                    .newGeoRadiusArgs()
                                    .includeDistance()     // 返回距离
                                    .sortAscending());      // 按距离排序
        } catch (Exception e) {
            logger.error("[GEO] 搜索失败 typeId={}", typeId, e);
            return Result.ok(Collections.emptyList());
        }

        // 2. 没有结果
        if (results == null || results.getContent().isEmpty()) {
            return Result.ok(Collections.emptyList());
        }

        // 3. 提取 shopId 列表，保持 GEO 返回顺序
        List<Long> shopIds = new ArrayList<>();
        Map<Long, Double> distanceMap = new HashMap<>();  // shopId → 距离
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> r : results.getContent()) {
            Long shopId = Long.valueOf(r.getContent().getName());
            shopIds.add(shopId);
            distanceMap.put(shopId, r.getDistance().getValue());
        }

        // 4. 批量查 MySQL
        List<Shop> shops = listByIds(shopIds);
        // 填入距离字段
        shops.forEach(shop -> {
            Double dist = distanceMap.get(shop.getId());
            shop.setDistance(dist != null ? dist : 0.0);
        });
        // ★ 按距离排序（listByIds 不保证顺序）
        shops.sort((a, b) -> Double.compare(a.getDistance(), b.getDistance()));

        return Result.ok(shops);
    }



    // ════════════════════════════════════════════════════════════════
    // 缓存写入工具方法
    // ════════════════════════════════════════════════════════════════

    /** 缓存正常店铺数据（逻辑过期） */
    private void cacheShop(Shop shop) {
        RedisData redisData = new RedisData();
        redisData.setExpireTime(LocalDateTime.now().plusMinutes(CACHE_SHOP_LOGICAL_TTL));
        redisData.setData(shop);
        stringRedisTemplate.opsForValue().set(
                CACHE_SHOP_KEY + shop.getId(),
                JSONUtil.toJsonStr(redisData),
                CACHE_SHOP_PHYSICAL_TTL, TimeUnit.HOURS   // 物理兜底 24h
        );
        if(shop.getX() != null && shop.getY() != null) {
            stringRedisTemplate.opsForGeo()
                    .add(SHOP_GEO_KEY + shop.getTypeId(),
                            new Point(shop.getX(),shop.getY()),
                            shop.getId().toString());
        }
    }

    /** 缓存空值（防穿透） */
    private void cacheNullValue(Long id) {
        RedisData redisData = new RedisData();
        redisData.setExpireTime(null);    // null 表示"已确认不存在"
        redisData.setData(null);          // null 数据
        stringRedisTemplate.opsForValue().set(
                CACHE_SHOP_KEY + id,
                JSONUtil.toJsonStr(redisData),
                CACHE_NULL_TTL, TimeUnit.MINUTES  // 短 TTL，2 分钟后可再次尝试
        );
        logger.debug("[缓存] 写入空值标记 shopId={} TTL={}min", id, CACHE_NULL_TTL);
    }

    // ════════════════════════════════════════════════════════════════
    // 降级：Redis 不可用时直接查 MySQL
    // ════════════════════════════════════════════════════════════════
    private Result fallbackToDb(Long id) {
        Shop shop = getById(id);
        if (shop == null) {
            return Result.fail("店铺不存在");
        }
        return Result.ok(shop);
    }

    // ════════════════════════════════════════════════════════════════
    // 分布式锁工具方法
    // ════════════════════════════════════════════════════════════════

    /** SET key value NX EX ttl — 原子抢锁 */
    private boolean tryLock(String key, String value, long ttl, TimeUnit unit) {
        Boolean flag = stringRedisTemplate.opsForValue()
                .setIfAbsent(key, value, ttl, unit);
        return Boolean.TRUE.equals(flag);
    }

    /** Lua 脚本释放锁（验明身份后才删） */
    private void releaseLock(String key, String value) {
        try {
            stringRedisTemplate.execute(UNLOCK_SCRIPT, Collections.singletonList(key), value);
        } catch (Exception e) {
            logger.error("[锁] 释放异常 key={}", key, e);
            // 锁有 TTL，到期自动释放，不影响业务
        }
    }

    /** 当前线程标识 */
    private String threadId() {
        return Thread.currentThread().getId() + "";
    }
}
