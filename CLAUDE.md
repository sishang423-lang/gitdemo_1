# CLAUDE.md

> Claude Code 项目理解文档 — 黑马点评 (hm-dianping)
> 生成于 2026-06-17。修改代码后请同步更新此文档。

---

## 一、项目一句话描述

仿大众点评的本地生活服务点评平台，Spring Boot 2.3.12 + MyBatis-Plus 3.4.3 + Redis + MySQL。教学项目/面试项目，核心功能已实现约 60%，部分模块为空壳。

---

## 二、技术栈速查

| 层 | 技术 | 版本 |
|---|---|---|
| 框架 | Spring Boot | 2.3.12.RELEASE |
| Java | JDK | 1.8 |
| ORM | MyBatis-Plus | 3.4.3 |
| 数据库 | MySQL (hmdp 库) | 5.x, 端口 3306 |
| 缓存 | Redis (Lettuce 连接池) | 端口 6379 |
| 工具 | Hutool, Lombok | 5.7.17 |
| 端口 | 应用端口 | 8081 |

---

## 三、启动命令

```bash
# 进入项目目录
cd hm-dianping

# 编译并启动
mvn spring-boot:run

# 或者先打 jar 再跑
mvn clean package -DskipTests
java -jar target/hm-dianping-0.0.1-SNAPSHOT.jar

# 运行测试
mvn test
```

**前置依赖**：MySQL 127.0.0.1:3306 (root/123456, hmdp 库)，Redis 192.168.88.161:6379 (密码 123456)。

---

## 四、项目结构（定义式）

```
hm-dianping/
├── pom.xml
├── CLAUDE.md                              ← 本文件
├── PROJECT_BLUEPRINT.md                    ← 详细蓝图（数据库、BUG、功能完成度）
├── INTERVIEW_QA.md                         ← 面试问答话术
└── src/
    ├── main/
    │   ├── java/com/hmdp/
    │   │   ├── HmDianPingApplication.java  ← 启动类
    │   │   ├── config/                     ← MVC配置、MyBatis配置、全局异常处理
    │   │   ├── controller/                 ← 9 个 Controller（部分空壳）
    │   │   ├── dto/                        ← Result、UserDTO、LoginFormDTO、ScrollResult
    │   │   ├── entity/                     ← 10 个实体类（对应 8 张表 + 2 个关联）
    │   │   ├── mapper/                     ← 10 个 Mapper（VoucherMapper 含 XML）
    │   │   ├── service/                    ← 接口 + impl（4 个有实现在用）
    │   │   └── utils/                      ← 拦截器、密码编码、Redis常量、ThreadLocal
    │   └── resources/
    │       ├── application.yaml
    │       ├── db/hmdp.sql                 ← 建表 + 测试数据
    │       └── mapper/VoucherMapper.xml
    └── test/java/com/hmdp/
        └── HmDianPingApplicationTests.java ← 空测试类
```

---

## 五、核心代码路径（改代码先看这里）

### 已完成实现（4 个 ServiceImpl）
| 文件 | 职责 |
|---|---|
| `service/impl/UserServiceImpl.java` | 短信验证码 + 登录（Redis Hash 存 token） |
| `service/impl/ShopServiceImpl.java` | 商铺缓存（旁路模式 + 空值防穿透，有 Bug） |
| `service/impl/ShopTypeServiceImpl.java` | 商铺类型缓存（无 TTL，有 Bug） |
| `service/impl/VoucherServiceImpl.java` | 优惠券/秒杀券创建 |

### 空壳实现（6 个 ServiceImpl — 接口已定义，方法体为空）
| 文件 | 待实现功能 |
|---|---|
| `BlogCommentsServiceImpl.java` | 评论 CRUD |
| `BlogServiceImpl.java` | 探店笔记服务端逻辑 |
| `FollowServiceImpl.java` | 关注/取关 |
| `SeckillVoucherServiceImpl.java` | 秒杀券查询 |
| `UserInfoServiceImpl.java` | 用户详情 |
| `VoucherOrderServiceImpl.java` | **秒杀下单（优先级最高）** |

### 关键工具类
| 文件 | 职责 |
|---|---|
| `utils/UserHolder.java` | ThreadLocal 持有当前用户 |
| `utils/RefreshTokenInterceptor.java` | order=0，全部路径，注入用户 + 刷新 token |
| `utils/LoginInterceptor.java` | order=1，校验登录态，返回 401 |
| `utils/RedisConstants.java` | 所有 Redis Key 前缀和 TTL 常量 |
| `utils/PasswordEncoder.java` | MD5 + 盐加密 |

---

## 六、认证流程（修改拦截器必读）

```
请求 → RefreshTokenInterceptor (order=0, /**)
       ├── 从 Header "authorization" 取 token
       ├── 查 Redis Hash: login:token:{token}
       ├── 反序列化 → UserHolder.saveUser(userDTO)
       ├── 刷新 token 过期时间（36000 分钟）
       └── return true（永不拦截）
     → LoginInterceptor (order=1, 排除白名单)
       ├── UserHolder.getUser() == null → 401
       └── 非 null → 放行
```

白名单路径：`/user/code`, `/user/login`, `/blog/hot`, `/shop-type/**`, `/shop/**`, `/upload/**`, `/voucher/**`

**注意**：`MvcConfig.java:29` 的 `"shop/**"` 缺少前导 `/`，是 `"shop/**"` 而非 `"/shop/**"`。Spring 的 `excludePathPatterns` 对缺少前导 `/` 的行为可能不一致，这是一个隐藏 Bug。

---

## 七、Redis Key 设计

```
login:code:{phone}           # 短信验证码，TTL 2分钟
login:token:{token}          # 用户登录态 (Hash)，TTL 36000分钟
cache:shop:{id}              # 商铺详情缓存，TTL 30分钟
cache:shopType               # 商铺类型列表，无 TTL ⚠️
lock:shop:{id}               # 商铺互斥锁（已定义常量，代码中未用）
seckill:stock:{voucherId}    # 秒杀库存（已定义，未使用）
blog:liked:{blogId}          # 点赞 ZSet（已定义，未使用）
feed:{userId}                # Feed 流（已定义，未使用）
shop:geo:{typeId}            # GEO 坐标（已定义，未使用）
sign:{userId}:{yyyyMM}       # 签到 BitMap（已定义，未使用）
```

---

## 八、已知 BUG（修改前注意）

| # | 位置 | 问题 | 状态 |
|---|---|---|---|
| 1 | ~~`ShopServiceImpl.java:53`~~ | ~~`set("cache:shop:","",...)` 缺少 id~~ | ✅ 已修复（缓存改用 RedisData 包装） |
| 2 | ~~`ShopServiceImpl.java:45`~~ | ~~`shopJson == ""` 用 `==` 比较字符串~~ | ✅ 已修复（改为 `StrUtil.isNotBlank` + JSON 解析） |
| 3 | `ShopTypeServiceImpl.java:49` | `set(CACHE_SHOP_TYPE_KEY, ...)` 未设过期时间，缓存永不过期 | ❌ 未修复 |
| 4 | `LoginInterceptor.java:14` | `this.stringRedisTemplate = stringRedisTemplate;` 无参构造中参数赋值给自己，field 永为 null | ❌ 未修复 |
| 5 | `RefreshTokenInterceptor.java:55` | ~~`afterCompletion()` 未调用 `UserHolder.removeUser()`~~ | ✅ 已修复 |
| 6 | `MvcConfig.java:29` | `"shop/**"` 缺少前导 `/`，实际应是 `"/shop/**"` | ❌ 未修复 |

**修复优先级**：#1（影响缓存穿透防护）> #4（当前未触发但危险）> #3（内存泄漏风险）> #2（逻辑冗余）> #6（行为不确定）

---

## 九、开发约定

### 代码风格
- 使用 Lombok `@Data` / `@NoArgsConstructor` / `@AllArgsConstructor`
- Controller 返回统一 `Result` 对象（success, errorMsg, data, total）
- Service 继承 MyBatis-Plus 的 `ServiceImpl<Mapper, Entity>`
- 使用 `@Resource` 注入（非 `@Autowired`）
- Redis 操作使用 `StringRedisTemplate`

### 数据流
- **查询**：Controller → Service → [Redis → MySQL] → Result
- **更新**：先更新 MySQL，再删除 Redis 缓存（旁路模式）
- **用户获取**：通过 `UserHolder.getUser()` 静态方法，不要从 request 传

### 空壳实现特征
- Controller/Service 方法体为 `return Result.fail("功能未完成！");` 或 `return Result.ok();`
- 不要重建文件，在现有空壳里填充逻辑

---

## 十、待实现功能优先级

| 优先级 | 功能 | 涉及文件 |
|---|---|---|
| 🔴 P0 | 秒杀下单（Lua 脚本 + 库存扣减 + 一人一单） | `VoucherOrderServiceImpl`, `VoucherOrderController` |
| 🔴 P0 | 秒杀券库存预热到 Redis | `VoucherServiceImpl`, `IVoucherOrderService` |
| 🟡 P1 | 关注/取关/共同关注（Redis Set + SINTER） | `FollowServiceImpl`, `FollowController` |
| 🟡 P1 | 点赞排行榜（ZSet 按时间排序） | `BlogServiceImpl` |
| 🟡 P1 | 缓存击穿保护（互斥锁/逻辑过期） | `ShopServiceImpl.queryById()` |
| 🟢 P2 | 签到（BitMap） | 新建 Controller/Service |
| 🟢 P2 | 附近的商铺（GEO） | `ShopController` |
| 🟢 P2 | 博客 Feed 推送（推模式） | `BlogServiceImpl` |
| 🟢 P2 | 博客评论 | `BlogCommentsServiceImpl` |
| 🟢 P3 | 登出（删除 Redis token key） | `UserServiceImpl` |

---

## 十一、相关文档

- [PROJECT_BLUEPRINT.md](PROJECT_BLUEPRINT.md) — 完整蓝图：数据库表结构、实体关系、功能完成度矩阵、架构细节、配置信息
- [INTERVIEW_QA.md](INTERVIEW_QA.md) — 16 道面试问答，每道题对应项目中的实际代码位置
- [pom.xml](pom.xml) — 完整依赖列表
- [application.yaml](src/main/resources/application.yaml) — 运行配置
- [hmdp.sql](src/main/resources/db/hmdp.sql) — 建表语句 + 测试数据

---

> **更新日志**
> - 2026-06-17 — 初始版本。基于代码全量扫描，修正了 PROJECT_BLUEPRINT.md 中 Bug #5 的状态（已修复）。
> - 2026-06-17 — **企业级升级**：ShopServiceImpl 重写为逻辑过期+互斥锁双模方案，RedisData 包装存储，物理 TTL 24h 兜底，线程池异步重建，守护线程+异常处理，Redis 降级到 MySQL。RedisConstants 重命名规范化。application.yaml Redis 连接池调优。
