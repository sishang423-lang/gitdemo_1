# 黑马点评 — 功能实现路线图

> 推荐实现顺序，按阶段排列。每个阶段内按优先级从上到下。
> 原则：**先修 Bug，再补核心流程，最后做锦上添花**。

---

## 阶段〇：筑基 — 修复已知 BUG（🔴 先做）

> **理由**：带着 Bug 开发新功能，后续排查问题会非常痛苦。这 4 个 Bug 修复量很小，先清掉。

| # | 文件 | 修复内容 | 预计工作量 |
|---|---|---|---|
| 0.1 | `ShopServiceImpl.java:53` | `"cache:shop:"` → `"cache:shop:" + id`，空值防穿透写入正确的 key | 1 分钟 |
| 0.2 | `ShopServiceImpl.java:45` | `shopJson == ""` → `shopJson.isEmpty()` 或直接删除整个 if 块（因为 `StrUtil.isNotBlank` 已经在前面对 "" 返回 false，这段代码死逻辑） | 1 分钟 |
| 0.3 | `LoginInterceptor.java:14` | 删除这行，字段 `stringRedisTemplate` 当前未使用；或者改为有参构造器接收 `StringRedisTemplate` | 2 分钟 |
| 0.4 | `MvcConfig.java:29` | `"shop/**"` → `"/shop/**"`（补前导斜杠） | 10 秒 |

**完成后验证**：`mvn spring-boot:run` 启动不报错，`/shop/1` 能正常返回数据。

---

## 阶段一：缓存升级 — 击穿保护 + 逻辑过期（🟡 高优先级）

> **理由**：缓存是全局基础设施，升级后所有读操作受益。而且互斥锁的写法秒杀模块复用。

| # | 功能 | 涉及文件 | 技术点 | 依赖 |
|---|---|---|---|---|
| 1.1 | **商铺缓存互斥锁防击穿** | `ShopServiceImpl.queryById()` | `SETNX` 获取锁 + 查 DB 重建缓存 + Lua 脚本释放锁 | 阶段〇 |
| 1.2 | **商铺缓存逻辑过期** | `ShopServiceImpl.queryById()` + `RedisData.java` | 物理不删 key，后台线程异步重建，线程池 | 1.1 |
| 1.3 | **商铺类型缓存加 TTL** | `ShopTypeServiceImpl.java:49` | `set(key, value, TTL, TimeUnit.MINUTES)` | 阶段〇 |

**1.1 实现要点**：
```
缓存未命中 → 尝试 SETNX lock:shop:{id} (TTL 10s)
           ├── 拿到锁 → 再查一次缓存（双重检查）→ 查 DB → 写缓存 → Lua 释放锁
           └── 没拿到 → sleep(50ms) → 递归重试（此时缓存已被第一个线程写入）
```

**为什么先做缓存升级而不是秒杀**：秒杀模块需要 `lock:shop:{id}` 的锁写法，这里先铺好路。

---

## 阶段二：秒杀核心链路（🔴 最高优先级 — 项目重点）

> **理由**：秒杀是面试问得最多的模块，也是技术上最难的部分。早做早安心。

| # | 功能 | 涉及文件 | 技术点 | 依赖 |
|---|---|---|---|---|
| 2.1 | **秒杀库存预热到 Redis** | `VoucherServiceImpl.java` + `SeckillVoucherServiceImpl.java` | 创建秒杀券时 `SET seckill:stock:{id} {stock}` | 无 |
| 2.2 | **Lua 脚本下单（原子扣减）** | `VoucherOrderServiceImpl.java` + Lua 脚本文件 | Lua 内完成：判库存 >0 → 判未重复下单 → 扣库存 → 标记用户 | 2.1 |
| 2.3 | **一人一单校验** | 同上 Lua 脚本 | Redis Set: `seckill:order:{voucherId}` 存已下单用户 ID | 2.2 |
| 2.4 | **异步下单** | 新建 `VoucherOrderHandler.java` | 消息队列/阻塞队列 → 消费者写 MySQL `tb_voucher_order` + 扣 `tb_seckill_voucher.stock` | 2.2 |
| 2.5 | **秒杀券下单 Controller** | `VoucherOrderController.java` | 对接 Service，返回下单结果 | 2.4 |

**2.2 Lua 脚本伪代码**：
```lua
local stockKey = KEYS[1]          -- seckill:stock:{voucherId}
local orderKey = KEYS[2]          -- seckill:order:{voucherId}
local userId = ARGV[1]

-- 1. 判库存
if tonumber(redis.call('GET', stockKey)) <= 0 then
    return 1  -- 库存不足
end

-- 2. 判是否重复下单
if redis.call('SISMEMBER', orderKey, userId) == 1 then
    return 2  -- 已抢过
end

-- 3. 扣库存 + 标记用户
redis.call('DECR', stockKey)
redis.call('SADD', orderKey, userId)
return 0  -- 成功
```

**为什么秒杀放第二而不是第一**：阶段一的互斥锁代码直接复用到秒杀的锁场景，写 Lua 脚本时对 Redis 命令也更熟悉。

---

## 阶段三：社交基础 — 关注 + 点赞（🟡 中等优先级）

> **理由**：关注是 Feed 推送的前置依赖，点赞排行榜是面试常考的数据结构题。

| # | 功能 | 涉及文件 | 技术点 | 依赖 |
|---|---|---|---|---|
| 3.1 | **关注/取关** | `FollowController.java` + `FollowServiceImpl.java` | `SADD`/`SREM` Redis Set + 写 MySQL 持久化 | 无 |
| 3.2 | **是否关注判断** | 同上 | `SISMEMBER` | 3.1 |
| 3.3 | **共同关注** | 同上 | `SINTER follow:{userId1} follow:{userId2}` 取交集 | 3.1 |
| 3.4 | **点赞升级为 ZSet** | `BlogController.java` + `BlogServiceImpl.java` | `ZADD blog:liked:{blogId} {timestamp} {userId}`，`ZSCORE` 判是否点赞，`ZREVRANGEBYSCORE` 排行榜 | 无 |
| 3.5 | **点赞排行榜接口** | 同上 | 按时间排序返回点赞用户列表（Top N） | 3.4 |

**3.1~3.3 实现要点**：
```
关注：SADD follow:{userId} {targetUserId} + MySQL insert
取关：SREM follow:{userId} {targetUserId} + MySQL delete
共同关注：SINTER follow:{userA} follow:{userB} → 返回共同关注列表
```

**3.4~3.5 要点**：现有代码是 `UPDATE tb_blog SET liked = liked + 1`，改为 Redis ZSet 后，点赞/取消/查榜全部走 Redis，MySQL 异步落盘。

---

## 阶段四：内容与交互 — 评论 + Feed 流（🟡 中等优先级）

> **理由**：评论是 Blog 模块的必要补充，Feed 流依赖关注关系（阶段三）。

| # | 功能 | 涉及文件 | 技术点 | 依赖 |
|---|---|---|---|---|
| 4.1 | **发表评论 + 回复** | `BlogCommentsController.java` + `BlogCommentsServiceImpl.java` | MySQL 写入 + `parent_id`/`answer_id` 实现嵌套回复 | 无 |
| 4.2 | **评论点赞** | 同上 | Redis ZSet 或 MySQL `liked` 字段 | 4.1 |
| 4.3 | **博客 Feed 推送（推模式）** | `BlogServiceImpl.java` 新建方法 | 发笔记 → 查粉丝列表 → `LPUSH feed:{followerId} {blogId}`（保留最近 1000 条） | 3.1 |
| 4.4 | **收件箱拉取** | 新建 `FeedController.java` | `LRANGE feed:{userId} 0 {offset+pageSize}` 分页拉取 | 4.3 |

**4.3~4.4 推模式要点**：
```
用户A发笔记
  → 查A的粉丝列表（Redis Set: follow:* 反向索引 或 MySQL）
  → 每个粉丝的收件箱 LPUSH feed:{粉丝id} {blogId}
  → LTRIM 保留最新 1000 条，防止 key 无限膨胀

粉丝登录后拉取：
  → LRANGE feed:{userId} {offset} {offset+5} 滚动分页
  → 根据 blogId 批量查 Blog 详情返回
```

---

## 阶段五：Redis 数据结构实操 — 签到 + GEO（🟢 较低优先级）

> **理由**：完全独立的功能，不依赖任何其他模块。面试时每种数据结构都能聊一段。

| # | 功能 | 涉及文件 | 技术点 | 依赖 |
|---|---|---|---|---|
| 5.1 | **用户签到** | 新建 `SignController.java` + 新建 `SignServiceImpl.java` | `SETBIT sign:{userId}:{yyyyMM} {dayOfMonth} 1` | 无 |
| 5.2 | **签到统计** | 同上 | `BITCOUNT sign:{userId}:{yyyyMM}` → 当月签到天数 | 5.1 |
| 5.3 | **连续签到天数** | 同上 | `BITFIELD sign:{userId}:{yyyyMM} GET u{dayOfMonth} 0` → Java 解析连续 1 的位数 | 5.1 |
| 5.4 | **商铺 GEO 录入** | 新建 `ShopGeoService` 或在 `ShopServiceImpl` | `GEOADD shop:geo:{typeId} {lng} {lat} {shopId}` | 无 |
| 5.5 | **附近商铺搜索** | `ShopController` 新增接口 | `GEOSEARCH shop:geo:{typeId} FROMLONLAT {lng} {lat} BYRADIUS {radius} km` | 5.4 |

**5.1~5.3 签到要点**：
```
签到：SETBIT sign:1:202606 17 1   ← 用户1在6月17日签到
查今天：GETBIT sign:1:202606 17   ← 返回 1 或 0
当月天数：BITCOUNT sign:1:202606  ← 返回签到总天数
连续签到：BITFIELD sign:1:202606 GET u17 0 → 解析最后连续1的位数
```

**5.4~5.5 GEO 要点**：
```
初始化：GEOADD shop:geo:1 116.397 39.908 1001  ← 类型1、坐标、商铺ID
搜索：GEOSEARCH shop:geo:1 FROMLONLAT 116.397 39.908 BYRADIUS 5 km WITHDIST
```

---

## 阶段六：收尾 — 登出 + 完善（🟢 最低优先级）

| # | 功能 | 涉及文件 | 技术点 | 依赖 |
|---|---|---|---|---|
| 6.1 | **用户登出** | `UserController.logout()` | `DELETE login:token:{token}` | 无 |
| 6.2 | **前端 axios 401 拦截跳转** | 前端代码（如存在） | 响应拦截 → 401 → `location.href = '/login'` | 6.1 |
| 6.3 | **补充单元测试** | `HmDianPingApplicationTests.java` | 对秒杀、关注、签到写关键路径测试 | 阶段二~五 |
| 6.4 | **秒杀超时关单 + 库存回补** | 新建定时任务 | RocketMQ 延迟消息 或 定时扫过期未支付订单 → 回补库存 | 阶段二 |

---

## 总结：推荐的开发顺序一览

```
阶段〇  修复 4 个 BUG                          ← 今天就能做完
  ↓
阶段一  缓存击穿保护（互斥锁）                   ← 为秒杀铺路
  ↓
阶段二  秒杀核心链路（Lua + 异步下单）           ← 项目重中之重
  ↓
阶段三  关注 + 点赞排行榜（Set + ZSet）          ← 社交基础
  ↓
阶段四  评论 + Feed 推送                        ← 依赖关注关系
  ↓
阶段五  签到 + GEO（BitMap + GEO）              ← 独立功能，随时可穿插
  ↓
阶段六  登出 + 测试完善                         ← 收尾工作
  ↓
阶段七  RabbitMQ 优化（异步下单 + 超时关单 + Feed推送 + 点赞落库）← 消息队列升级
```

**时间估算**（假设每天 2~3 小时编码）：

| 阶段 | 预计天数 |
|---|---|
| 阶段〇 | 0.5 天 |
| 阶段一 | 1~2 天 |
| 阶段二 | 3~4 天（最复杂） |
| 阶段三 | 2~3 天 |
| 阶段四 | 2~3 天 |
| 阶段五 | 1~2 天 |
| 阶段六 | 1 天 |
| 阶段七（RabbitMQ） | 2~3 天 |
| **合计** | **约 13~19 天** |

---

## 每个阶段完成后的自测清单

### 阶段一完成检查
- [ ] 用不存在的 ID 反复请求 `/shop/1`，确认缓存空值只写一次，不穿透 DB
- [ ] 缓存过期后并发请求同一商铺，DB 日志只有一条 SQL

### 阶段二完成检查
- [ ] 用 JMeter/Postman 并发 100 请求秒杀接口，库存扣减数 = 秒杀券总量，不超卖
- [ ] 同一用户反复请求，只成功一次
- [ ] MySQL `tb_voucher_order` 最终有对应订单记录

### 阶段三完成检查
- [ ] 关注后 Redis Set 有数据，MySQL 有记录；取关后两边都删
- [ ] 共同关注返回正确交集
- [ ] 点赞排行榜按时间倒序，同一用户不重复

### 阶段四完成检查
- [ ] 评论嵌套回复展示正确
- [ ] A 关注 B 后，B 发笔记，A 的 Feed 流第一条是该笔记

### 阶段五完成检查
- [ ] 签到后 BITCOUNT +1，跨天后连续签到天数正确
- [ ] GEO 搜索 5km 内商铺，距离排序正确

---

> **建议**：每天开始编码前先看一遍这个文档，确认当前阶段和依赖关系。一个阶段全部自测通过后再进入下一阶段。

---

## 阶段七（独立）：RabbitMQ 消息队列优化（全部功能完成后）

> **原则**：先用简单方案（BlockingQueue、定时任务）把功能跑通，全部验收后再统一换 RabbitMQ。不边写功能边换中间件。

### 7.1 秒杀异步下单替换（🔴 最高优先级）

**现状**：[VoucherOrderHandler.java](hm-dianping/src/main/java/com/hmdp/handler/VoucherOrderHandler.java) 用 `LinkedBlockingQueue`（内存队列）缓冲订单。

**问题**：JVM 重启/崩溃 → 内存队列里的订单**永久丢失**。

**升级方案**：

```
当前                          替换后
────                          ─────
LinkedBlockingQueue(内存)      RabbitMQ（磁盘 + 集群）
offer(order)                   rabbitTemplate.convertAndSend("seckill.order", order)
take() 阻塞消费                 @RabbitListener 消费
崩了丢消息                     消息持久化，重启不丢
```

**涉及文件**：
- 新建 `RabbitMQConfig.java`（声明 Exchange、Queue、Binding）
- 修改 `VoucherOrderServiceImpl.java`：`submit(order)` → `rabbitTemplate.convertAndSend(...)`
- 修改 `VoucherOrderHandler.java`：`take()` → `@RabbitListener` 消费
- 配置死信队列（消费失败 3 次后人工处理）
- `application.yaml` 新增 RabbitMQ 连接配置

---

### 7.2 订单超时关单 + 库存回补（🔴 最高优先级 — 填补空白）

**现状**：**完全没做**。用户秒杀成功但不支付，库存永远锁住。

**方案**：RabbitMQ **延迟消息**（死信交换机 TTL 方式 或 插件方式）。

```
用户秒杀成功（创建订单，status=1 未支付）
  │
  ├─→ 发延迟消息："15分钟后检查订单 {orderId}"
  │
  │  ...15分钟后...
  │
  ▼
消费者收到消息
  ├─ 查订单 status
  │   ├─ status=2（已支付）→ 什么都不做
  │   └─ status=1（未支付）→ 取消订单（status=4）
  │                         → INCR seckill:stock:{voucherId}（回补库存）
  │                         → 可选：从 seckill:order Set 移除用户
```

**延迟消息实现（无插件方案）**：

```
┌─ seckill.delay.exchange ──────────────────────────────────┐
│                                                           │
│  消息投递 → 带 TTL 15 分钟                                  │
│    ↓                                                      │
│  seckill.delay.queue（TTL 15 分钟，无消费者）                │
│    │  过期后自动转发到 ↓                                     │
│  seckill.order.dead.exchange（dlx）                        │
│    ↓                                                      │
│  seckill.timeout.queue（真正消费的队列）                      │
│    ↓                                                      │
│  @RabbitListener → 判断支付状态 → 关单/忽略                 │
│                                                           │
└───────────────────────────────────────────────────────────┘
```

**涉及文件**：
- `RabbitMQConfig.java` 新增延迟队列相关 Bean
- 新建 `OrderTimeoutConsumer.java`（消费者）
- 修改 `VoucherOrderServiceImpl.java`：下单成功后发延迟消息

---

### 7.3 博客 Feed 推送（🟡 中等优先级 — 阶段四时先用简单方案）

**现状**：未实现（阶段四从 `BlockingQueue` 起步）。

**方案**：Fanout Exchange 广播给每个粉丝的队列。

```
用户 A（被 500 人关注）发笔记
  │
  └─→ rabbitTemplate.convertAndSend("blog.fanout.exchange", "", blogMsg)
         │
         ├─→ Queue: feed:粉丝1 → @RabbitListener → LPUSH feed:{粉丝1} {blogId}
         ├─→ Queue: feed:粉丝2 → @RabbitListener → LPUSH feed:{粉丝2} {blogId}
         ├─→ ...
         └─→ Queue: feed:粉丝500 → 异步，不阻塞主线程
```

**涉及文件**：
- `RabbitMQConfig.java` 新增 Fanout Exchange
- 新建 `FeedPushConsumer.java`
- 修改 `BlogController.saveBlog()`：发消息

---

### 7.4 点赞异步落库（🟡 中等优先级）

**现状**：未实现（阶段三从同步方案起步）。

**方案**：点赞走 Redis ZSet 实时返回 + 消息队列异步同步 MySQL。

```
用户点赞
  │
  ├─→ ZADD blog:liked:{blogId} {timestamp} {userId}  ← Redis 实时
  └─→ rabbitTemplate.convertAndSend("blog.like", {blogId, userId})  ← 异步
         │
         ▼
      @RabbitListener → UPDATE tb_blog SET liked = liked + 1
```

**涉及文件**：
- `RabbitMQConfig.java` 新增点赞队列
- 新建 `LikeSyncConsumer.java`

---

### 7.5 缓存一致性通知（🟢 低优先级 — 单机无用，多机有用）

**现状**：更新店铺后 `delete(CACHE_SHOP_KEY + id)` 只删本机 Redis。

**方案**：多实例部署时，发布缓存失效事件，所有实例各自删缓存。

```
实例A 更新店铺
  │
  └─→ rabbitTemplate.convertAndSend("cache.invalidate", "shop:1")
         │
         ├─→ 实例A @RabbitListener → delete cache:shop:1
         ├─→ 实例B @RabbitListener → delete cache:shop:1（重连的 Redis 也清了）
         └─→ 实例C @RabbitListener → delete cache:shop:1
```

---

## RabbitMQ 总体配置规划

```yaml
# application.yaml
spring:
  rabbitmq:
    host: 192.168.88.161
    port: 5672
    username: admin
    password: admin123
    # 生产者确认（保证消息不丢）
    publisher-confirm-type: correlated
    publisher-returns: true
    # 消费者手动 ACK
    listener:
      simple:
        acknowledge-mode: manual
        retry:
          enabled: true
          max-attempts: 3
```

---

## RabbitMQ Exchange/Queue 全景

```
┌─────────────────────────────────────────────────────────────┐
│                        RabbitMQ                              │
│                                                             │
│  生产者                          Exchange        消费者       │
│  ──────                          ────────        ──────      │
│                                                             │
│  秒杀下单 ──→ seckill.order.direct ──→ order.queue ──→ 落库  │
│  超时关单 ──→ seckill.delay.ttl ──→ timeout.queue ──→ 关单  │
│  发笔记   ──→ blog.fanout ──→ feed.{userId} ──→ 推Feed      │
│  点赞    ──→ blog.like.direct ──→ like.queue ──→ 同步MySQL   │
│  更新店铺 ──→ cache.invalidate ──→ cache.{node}.queue ──→ 删缓存│
│                                                             │
└─────────────────────────────────────────────────────────────┘
```

---

## 阶段七优先级排序

| # | 功能 | 优先级 | 原因 | 依赖 |
|---|---|---|---|---|
| 7.1 | 秒杀异步下单替换 BlockingQueue | 🔴 P0 | 当前方案重启丢消息 | 阶段二完成 |
| 7.2 | 订单超时关单 + 库存回补 | 🔴 P0 | **填补空白**，当前完全不处理 | 7.1 |
| 7.3 | Feed 推送 Fanout 广播 | 🟡 P1 | 大量粉丝时不阻塞 | 阶段四 |
| 7.4 | 点赞异步落库 | 🟡 P1 | 减少用户感知延迟 | 阶段三 |
| 7.5 | 多实例缓存一致性 | 🟢 P2 | 单机用不上 | 部署多实例时
