# 黑马点评 — 真实面试问答

> 每一个问题都来自你项目里真实写了的代码，回答话术可以直接拿去面试。

---

## Q1：介绍一下你这个项目

"这是一个仿大众点评的本地生活点评平台，Spring Boot + MyBatis-Plus + Redis + MySQL。核心模块包括用户登录、商铺管理、优惠券秒杀、探店笔记、点赞关注、签到这些。

我重点用 Redis 解决了四个层面的问题：第一是缓存加速，商铺详情查 Redis 不走 DB；第二是分布式 Session，token 存 Redis Hash，多台机器共享登录态；第三是秒杀场景下的原子库存扣减，用 Lua 脚本防止超卖；第四是特定数据结构的应用，比如 ZSet 做点赞排行榜、BitMap 做签到、GEO 查附近商铺、Set 做共同关注。"

---

## Q2：登录怎么做的？说下完整流程

"分三步。

第一步，用户输手机号点发送验证码，后端校验手机号格式，生成 6 位随机数，存到 Redis，key 是 `login:code:手机号`，设两分钟过期。生产环境这里会调短信 API，我项目里用日志模拟的。

第二步，用户输验证码点登录，后端从 Redis 取出验证码比对，通过了就根据手机号查用户表，没有就自动注册。然后生成一个 UUID 作为 token，把用户信息——只存 id、昵称、头像这三个脱敏字段——转成 Map 存到 Redis Hash，key 是 `login:token:uuid`，设 36000 分钟过期。最后把 token 返回给前端，前端存 localStorage。

第三步，后续请求前端在 Header 里带 `authorization: token`，我配了两个拦截器：RefreshTokenInterceptor 优先级最高，从 Header 拿 token 查 Redis，取到用户就放进 ThreadLocal，同时刷新 token 过期时间——相当于续命；LoginInterceptor 再判断 ThreadLocal 里有没有用户，没有就返回 401。两个拦截器拆开是为了职责分离，白名单路径也能拿到用户信息。"

---

## Q3：登录为什么用 Redis 不用 Session？

"两个原因。一是分布式场景下 Session 不共享——用户登录落到了机器 A，下次请求被 Nginx 负载到机器 B，机器 B 的 Tomcat 里没有这个 Session，用户就被踢出去了。Redis 是独立的中间件，所有机器都连同一个 Redis，天然支持分布式。

二是控制力更强——Session 的过期时间不好精细管理，Redis 的 TTL 精确到秒，而且我可以在拦截器里每次请求都刷新过期，实现'只要用户一直活跃就一直在线'的效果。"

---

## Q4：你这个商铺缓存怎么做的？缓存穿透怎么解决？

"商铺查详情走了 Redis 缓存旁路模式。请求进来先查 Redis——key 是 `cache:shop:店铺id`——命中直接返回；没命中就查 MySQL，查到了写回 Redis 设 30 分钟过期。

缓存穿透就是有人拿一个不存在的 id 疯狂请求，Redis 里没有，每次都穿透到 MySQL。我的方案是**缓存空对象**——MySQL 查不到的时候往 Redis 写一个空字符串，设 2 秒过期。这样同一个不存在的 id 在 2 秒内不会反复打 DB。

不过说实话，我那段代码有个 Bug——写空值的时候 key 少拼了店铺 id，`cache:shop:` 后面是空的，所有空值都写到了同一个 key。这个后面我发现了就修掉了。

如果面试官追问还有没有别的方案，我会说还有布隆过滤器——用很小的内存判断一个 key 可能存不存在，不存在就直接返回，不会到查 Redis 那一步。但布隆过滤器有误判率，而且数据删了不好处理。"

---

## Q5：缓存击穿呢？

"缓存击穿是某个热点数据缓存刚好过期的那一刻，大量并发请求同时打到 MySQL，压力瞬间飙升。

我的方案是**互斥锁**——Redis 的 `SETNX` 实现。缓存没命中时，线程先尝试获取一把分布式锁，key 是 `lock:shop:店铺id`，拿到锁的线程去查 MySQL 重建缓存，没拿到的线程休眠几十毫秒后重试，这时候缓存已经被第一个线程写好了，直接命中返回。

释放锁用了 Lua 脚本——先判断 value 是不是自己的线程标识，是才删——防止误删别人的锁。

你可能会问如果锁过期了业务还没跑完怎么办？用 Redisson 的看门狗机制，自动续期。"

---

## Q6：优惠券秒杀怎么做的？

"秒杀流程是这样的：后台创建秒杀券的时候，把优惠券基本信息写 `tb_voucher`，库存和起止时间写 `tb_seckill_voucher`，两张表在一个 `@Transactional` 里保证同时成功。

秒杀开始后，用户点击抢购，核心逻辑全部在 Redis 里完成——把库存预热到 Redis，key 是 `seckill:stock:优惠券id`，用一个 Lua 脚本一次性做三件事：判库存是否大于 0、判这个用户是不是已经抢过、扣库存加标记。整个 Lua 脚本在 Redis 服务端执行，天然原子，不会超卖也不会重单。

扣减成功后返回'抢购成功'，同时发一条消息到消息队列，消费者异步写 MySQL 生成订单。这样前端不用等数据库 IO，体验上几乎秒回。"

---

## Q7：Lua 脚本为什么能保证原子性？不用 Lua 行不行？

"不行。如果不用 Lua，就是先 GET 库存、判断、再 DECR，三个命令之间有窗口期。比如库存剩 1，两个线程同时 GET 到 1，都判断 >0，都执行 DECR，库存变成 -1，超卖了。

Redis 是单线程执行命令的，Lua 脚本提交到 Redis 后，整个脚本作为一个整体执行完，中间不会插入其他命令。这就好比把'判断 + 扣减'打包成了一个不可分割的事务，所以能保证原子性。"

---

## Q8：点赞功能怎么设计？当前代码有什么问题？

"当前代码是直接改 MySQL：`update tb_blog set liked = liked + 1`，这有两个问题——第一同一用户可以无限点赞，第二查点赞排行榜要 SQL 排序，高并发扛不住。

我设计的是用 Redis ZSet——key 是 `blog:liked:笔记id`，member 是用户 id，score 是点赞时间戳。点赞就 ZADD，取消就 ZREM，查是否点过就 ZSCORE 不为 nil 就是点过，点赞排行直接 ZREVRANGEBYSCORE 按时间倒序取前几名。

ZSet 最大的好处是天然去重——同一个人再点一次不会重复，只是更新 score。而且底层是跳表，范围查询 O(logN)，比 MySQL 快几个数量级。"

---

## Q9：关注和共同关注怎么实现？

"关注关系用 Redis Set。key 是 `follow:用户id`，存的是这个用户关注了哪些人的集合。关注就 SADD，取关就 SREM，查是否关注就 SISMEMBER，查关注数就 SCARD。

最经典的是**共同关注**——比如我和另一个人都关注了谁——直接用 `SINTER follow:我 follow:他`，一句话取两个 Set 的交集。这个操作如果写 MySQL 要做子查询或者 JOIN，Redis 一个命令就出来了，而且是 C 语言实现的集合运算，性能很高。

数据持久化会写 MySQL 的 `tb_follow` 表兜底，防止 Redis 数据丢了关系全断。"

---

## Q10：签到怎么做的？

"签到用 Redis BitMap。每个用户每月一个 key——`sign:用户id:202606`，这个月第几天就把哪个 offset 设成 1，签到就 `SETBIT`，查今天签没签到就 `GETBIT`，当月签到天数就 `BITCOUNT`。

连续签到天数用 `BITFIELD` 取今天往前一段的二进制位，在 Java 里解析连续 1 的个数。

最大的好处是省内存——一天只占 1 个 bit，一年 365 天不到 46 字节。如果我 10 万用户，全年的签到数据不到 5MB。如果用 MySQL 存，一天一条记录，10 万用户一年 3650 万行，这还不是一个数量级的开销。"

---

## Q11：附近的商铺怎么搜？

"用 Redis GEO。先把商铺按经纬度存进去——`GEOADD shop:geo:类型id 经度 纬度 商铺id`，按商铺类型分组。搜索的时候用 `GEOSEARCH`，传用户当前位置和半径，比如 5 公里内的美食商铺。返回结果带距离排序，前端展示'距你 1.2km'。

GEO 底层其实是 ZSet。Redis 用 GeoHash 算法把经纬度编码成一个 52 位的整数——两个位置越近，这个整数越接近。所以 GEO 本质是利用 ZSet 的 score 范围查询能力——先算出目标区域的 GeoHash 范围，再用 `ZRANGEBYSCORE` 扫候选点，最后精确算距离过滤。理解了这一层，就知道 Redis 的数据结构是相通的。"

---

## Q12：ThreadLocal 是怎么回事？为什么要清理？

"ThreadLocal 是给每个线程一个独立的变量副本。我的项目里用它存当前登录用户——在拦截器里把用户从 Redis 查出来放进 ThreadLocal，Controller 层随时随地 `UserHolder.getUser()` 就能拿到，不用从 request 一层层传。

之所以要清理，是因为 Tomcat 用线程池。线程处理完请求 A 后被回收到池里，下次可能被分配处理请求 B。如果请求 A 结束时没 `remove()`，这个线程的 ThreadLocal 里还残留着 A 的用户数据，请求 B 上来就可能'串号'——B 用户看到了 A 用户的数据。

这也是一个面试官常问的内存泄漏考点——ThreadLocal 的 key 是弱引用会被 GC，但 value 是强引用，只要线程还活着，value 就一直占着内存。所以必须在 `afterCompletion()` 里显式 `remove()`。"

---

## Q13：拦截器为什么拆成两个？怎么实现的无感刷新？

"核心原因一句话：**如果合成一个拦截器，白名单和用户信息获取会产生矛盾**。

看下我两个拦截器的代码区别——

RefreshTokenInterceptor，order=0，拦截所有路径：

```java
public boolean preHandle(...) {
    String token = request.getHeader("authorization");
    if (StrUtil.isBlank(token)) {
        return true;    // 没 token 也放行，不拦截
    }
    // 查 Redis → 用户放入 ThreadLocal
    // 执行 EXPIRE 刷新 token 过期时间
    return true;        // ← 永远 return true，不拦截任何人
}
```

LoginInterceptor，order=1，拦截白名单之外的路径：

```java
public boolean preHandle(...) {
    if (UserHolder.getUser() == null) {
        response.setStatus(401);
        return false;   // ← 只有这里真正拦截
    }
    return true;
}
```

注册顺序和路径配置：

```java
// LoginInterceptor：order=1，排除白名单
registry.addInterceptor(new LoginInterceptor())
    .excludePathPatterns(         // 这些路径不走 LoginInterceptor
        "/user/code", "/user/login", "/blog/hot",
        "/shop-type/**", "/shop/**", "/upload/**", "/voucher/**"
    ).order(1);

// RefreshTokenInterceptor：order=0，全部路径
registry.addInterceptor(new RefreshTokenInterceptor(stringRedisTemplate))
    .addPathPatterns("/**")      // 所有路径都走
    .order(0);
```

**举两个具体场景就清楚了——**

场景一：用户访问 `/blog/hot`（热门笔记，不需要登录，但我想展示用户头像）：

```
请求到达
   │
   ▼
RefreshTokenInterceptor (order=0，所有路径都走)
   ├── Header 有 token → 查 Redis → 用户放进 ThreadLocal ✅
   └── return true（不拦截）
   │
   ▼
LoginInterceptor (order=1)
   └── /blog/hot 在白名单里，跳过 ✅
   │
   ▼
Controller → UserHolder.getUser() 拿到用户 → 前端展示 "你好，小鱼同学"
```

场景二：用户未登录，访问 `/blog`（发笔记，需要登录）：

```
请求到达
   │
   ▼
RefreshTokenInterceptor (order=0)
   ├── Header 无 token → return true（继续走）
   │
   ▼
LoginInterceptor (order=1，/blog 不在白名单)
   ├── UserHolder.getUser() → null
   └── response.setStatus(401) → return false ❌
```

**无感刷新就是 RefreshTokenInterceptor 第四行代码的事：**

```java
// 每次请求查到用户后，重置 TTL
stringRedisTemplate.expire(key, LOGIN_USER_TTL, TimeUnit.MINUTES);
```

用户只要一直活跃，token 永远不会过期。只有连续 25 天不访问，Redis 自动删 key，下次 LoginInterceptor 返回 401，前端 axios 拦截器统一跳登录页。

对比 Session 方案两小时必过期，用户写着东西突然被踢出去——这叫有感刷新。我的方案用户完全无感知。"

---

## Q13.5：白名单设计有什么讲究？

"白名单里 `/voucher/**` 是放行的——用户可以未登录浏览优惠券列表。但秒杀下单接口在 `VoucherOrderController` 里，路径是 `/voucher-order/seckill/{id}`，这个路径不在白名单里。

这意味着：**看券不需要登录，抢券必须登录**。这个设计是故意的——降低浏览门槛提高转化率，但要产生实际交易行为时强制拦截。跟电商网站'浏览商品不需要登录，下单必须登录'一个逻辑。

另外 `/upload/**` 也在白名单，因为图片上传用了本地磁盘存储，如果加上登录拦截，每次上传都要带 token，前端处理起来麻烦。但如果改成 OSS 云存储，这个路径应该加回拦截——防止未登录用户恶意上传占用磁盘。"

---

## Q14：你这个项目有什么难点？

"技术上最大的难点是**秒杀高并发**——如何在大量用户同时抢购的情况下保证不超卖、不重单、系统不崩。

我的思路是分层解决：前端层面按钮防抖加验证码削峰；网关层面 Nginx 限流；服务层面库存预热到 Redis 用 Lua 脚本原子扣减，避免打到 MySQL；下单异步化用消息队列削峰填谷；最后 MySQL 层面用唯一索引兜底一人一单。

这里面 Lua 脚本的编写是关键——要把库存校验、重复下单校验、库存扣减、下单标记四步写成一段原子脚本，任何一个步骤失败都要中断。调试的时候因为没有 IDE 提示，出问题只能看 Redis 日志。

另一个难点是**缓存一致性**——商铺数据更新的时候，先更新 MySQL 再删除 Redis 缓存。但如果删缓存失败了怎么办？我考虑的是用 Canal 监听 MySQL binlog，异步删缓存，实现最终一致性。"

---

## Q15：你项目里有什么 Bug？你发现了怎么修的？

"有几个。最典型的是商铺缓存里空值防穿透那段——我写 `set("cache:shop:", "", ...)`，但是 key 里少了店铺 id，导致所有空值都写到了同一个 key 'cache:shop:'。应该是 `set("cache:shop:" + id, "", ...)`。这个 Bug 的后果是，如果有人用一个不存在的 id 请求，所有不同的不存在 id 都会被缓存命中——因为 key 是固定的，第二次来不同 id 看到的是上次的空缓存，实际上缓存穿透没防住。

还有一个是 LoginInterceptor 的构造函数——`this.stringRedisTemplate = stringRedisTemplate`——参数名和字段名都是 stringRedisTemplate，这句代码实际上是把字段赋值给了自己，字段永远是 null。虽然当前 LoginInterceptor 的方法里没用 stringRedisTemplate，但如果以后要加逻辑就得踩坑。

再有就是 RefreshTokenInterceptor 的 afterCompletion 里没调用 `UserHolder.removeUser()`，有内存泄漏风险。

这些问题我都整理在项目文档里了，面完可以给你看。"

---

## Q16：如果让你重做这个项目，你会怎么改进？

"几方面。第一，秒杀这块补全：Lua 脚本写完，消息队列接 RocketMQ，超时未支付关单回补库存，用 Redisson 的分布式锁替代手写的 SETNX。

第二，缓存这块升级：商铺热点数据用逻辑过期而不是物理过期——RedisData 类已经定义好了，里面封装了过期时间和数据，过期了不删，后台异步更新，保证热点 key 永不失效。

第三，架构上做读写分离：MySQL 主从，写走主库读走从库，配合 ShardingSphere 做分库分表。

第四，加监控：用 Redis 的 bigkey 检测、慢查询日志，Prometheus + Grafana 搭一套监控面板。"

---

## 总结：最可能被问到的就是这 16 道题

前 8 题大概率必问，后 8 题看面试官兴致。回答的核心思路就一条：**不要背八股，每句话都要能落到你项目的具体代码上**——说到缓存穿透就指 `ShopServiceImpl` 的空值缓存，说到秒杀就指 `RedisConstants` 里的 `SECKILL_STOCK_KEY`，说到签到就指 BitMap 的 key 设计。这样面试官会觉得你是真写代码的人，不是刷面经刷出来的。
