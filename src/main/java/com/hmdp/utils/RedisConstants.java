package com.hmdp.utils;

public class RedisConstants {

    // ======================== 登录相关 ========================
    public static final String LOGIN_CODE_KEY = "login:code:";
    public static final Long LOGIN_CODE_TTL = 2L;           // 分钟
    public static final String LOGIN_USER_KEY = "login:token:";
    public static final Long LOGIN_USER_TTL = 36000L;       // 分钟（25天）

    // ======================== 商铺缓存 ========================
    public static final String CACHE_SHOP_KEY = "cache:shop:";
    public static final Long CACHE_SHOP_LOGICAL_TTL = 30L;  // 分钟 — 逻辑过期（热点数据）
    public static final Long CACHE_SHOP_PHYSICAL_TTL = 24L; // 小时 — 物理兜底 TTL（Redis 最终清理冷数据）

    // ======================== 商铺缓存互斥锁 ========================
    public static final String LOCK_SHOP_KEY = "lock:shop:";
    public static final Long LOCK_SHOP_TTL = 10L;           // 秒 — 锁持有时间

    // ======================== 缓存空值防穿透 ========================
    public static final Long CACHE_NULL_TTL = 2L;           // 分钟 — 空值标记过期（短，让真实数据尽快覆盖）

    // ======================== 商铺类型缓存 ========================
    public static final String CACHE_SHOP_TYPE_KEY = "cache:shopType";
    public static final Long CACHE_SHOP_TYPE_LOGICAL_TTL = 30L;  // 分钟

    // ======================== 秒杀 ========================
    public static final String SECKILL_STOCK_KEY = "seckill:stock:";     // 库存
    public static final String SECKILL_ORDER_KEY = "seckill:order:";     // 已下单用户 Set（一人一单）

    // ======================== 点赞 ========================
    public static final String BLOG_LIKED_KEY = "blog:liked:";

    // ======================== Feed 流 ========================
    public static final String FEED_KEY = "feed:";

    // ======================== 商铺 GEO ========================
    public static final String SHOP_GEO_KEY = "shop:geo:";

    // ======================== 关注 ========================
    public static final String FOLLOW_KEY = "follow:";          // 关注集合（我关注了谁）
    public static final String FANS_KEY   = "fans:";            // 粉丝集合（谁关注了我）— Feed 推送用

    // ======================== 签到 ========================
    public static final String USER_SIGN_KEY = "sign:";

}
