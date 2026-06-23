# 黑马点评 (hm-dianping) — 项目蓝图

> 自动生成于 2026-06-15，用于上下文管理。后续修改代码后请同步更新本文档。

---

## 一、项目概览

| 属性 | 值 |
|---|---|
| **项目名** | hm-dianping（黑马点评） |
| **描述** | 仿大众点评的本地生活服务点评平台 |
| **Spring Boot** | 2.3.12.RELEASE |
| **Java** | 1.8 |
| **ORM** | MyBatis-Plus 3.4.3 |
| **数据库** | MySQL 5.x（hmdp 库） |
| **缓存** | Redis（Lettuce 连接池） |
| **工具库** | Hutool 5.7.17, Lombok |
| **端口** | 8081 |

---

## 二、项目结构

```
hm-dianping/
├── pom.xml                                          # Maven 依赖配置
└── src/
    ├── main/
    │   ├── java/com/hmdp/
    │   │   ├── HmDianPingApplication.java           # Spring Boot 启动类
    │   │   ├── config/
    │   │   │   ├── MvcConfig.java                   # MVC 配置（拦截器注册）
    │   │   │   ├── MybatisConfig.java               # MyBatis-Plus 分页插件
    │   │   │   └── WebExceptionAdvice.java          # 全局异常处理
    │   │   ├── controller/
    │   │   │   ├── BlogCommentsController.java      # 博客评论（空壳）
    │   │   │   ├── BlogController.java              # 探店笔记
    │   │   │   ├── FollowController.java            # 关注（空壳）
    │   │   │   ├── ShopController.java              # 商铺管理
    │   │   │   ├── ShopTypeController.java          # 商铺类型
    │   │   │   ├── UploadController.java            # 图片上传
    │   │   │   ├── UserController.java              # 用户登录/信息
    │   │   │   ├── VoucherController.java           # 优惠券管理
    │   │   │   └── VoucherOrderController.java      # 秒杀下单（未完成）
    │   │   ├── dto/
    │   │   │   ├── LoginFormDTO.java                # 登录请求体
    │   │   │   ├── Result.java                      # 统一响应体
    │   │   │   ├── ScrollResult.java                # 滚动分页结果
    │   │   │   └── UserDTO.java                     # 脱敏用户信息
    │   │   ├── entity/
    │   │   │   ├── Blog.java                        # 探店笔记
    │   │   │   ├── BlogComments.java                # 笔记评论
    │   │   │   ├── Follow.java                      # 关注关系
    │   │   │   ├── SeckillVoucher.java              # 秒杀券（关联 tb_voucher）
    │   │   │   ├── Shop.java                        # 商铺
    │   │   │   ├── ShopType.java                    # 商铺类型
    │   │   │   ├── User.java                        # 用户
    │   │   │   ├── UserInfo.java                    # 用户详情
    │   │   │   ├── Voucher.java                     # 优惠券
    │   │   │   └── VoucherOrder.java                # 秒杀订单
    │   │   ├── mapper/
    │   │   │   ├── BlogCommentsMapper.java
    │   │   │   ├── BlogMapper.java
    │   │   │   ├── FollowMapper.java
    │   │   │   ├── SeckillVoucherMapper.java
    │   │   │   ├── ShopMapper.java
    │   │   │   ├── ShopTypeMapper.java
    │   │   │   ├── UserInfoMapper.java
    │   │   │   ├── UserMapper.java
    │   │   │   ├── VoucherMapper.java               # 含自定义 SQL
    │   │   │   └── VoucherOrderMapper.java
    │   │   ├── service/
    │   │   │   ├── IBlogCommentsService.java
    │   │   │   ├── IBlogService.java
    │   │   │   ├── IFollowService.java
    │   │   │   ├── ISeckillVoucherService.java
    │   │   │   ├── IShopService.java
    │   │   │   ├── IShopTypeService.java
    │   │   │   ├── IUserInfoService.java
    │   │   │   ├── IUserService.java
    │   │   │   ├── IVoucherOrderService.java
    │   │   │   ├── IVoucherService.java
    │   │   │   └── impl/
    │   │   │       ├── BlogCommentsServiceImpl.java  # 空实现
    │   │   │       ├── BlogServiceImpl.java          # 空实现
    │   │   │       ├── FollowServiceImpl.java        # 空实现
    │   │   │       ├── SeckillVoucherServiceImpl.java # 空实现
    │   │   │       ├── ShopServiceImpl.java          # ★ 含 Redis 缓存逻辑
    │   │   │       ├── ShopTypeServiceImpl.java      # ★ 含 Redis 缓存逻辑
    │   │   │       ├── UserInfoServiceImpl.java      # 空实现
    │   │   │       ├── UserServiceImpl.java          # ★ 登录/验证码逻辑
    │   │   │       ├── VoucherOrderServiceImpl.java  # 空实现
    │   │   │       └── VoucherServiceImpl.java       # ★ 秒杀券创建逻辑
    │   │   └── utils/
    │   │       ├── LoginInterceptor.java             # 登录拦截器（有 Bug）
    │   │       ├── PasswordEncoder.java              # MD5+盐 密码加密
    │   │       ├── RedisConstants.java               # Redis Key 常量
    │   │       ├── RedisData.java                    # 逻辑过期封装对象
    │   │       ├── RefreshTokenInterceptor.java      # Token 刷新拦截器（有 Bug）
    │   │       ├── RegexPatterns.java                # 正则常量
    │   │       ├── RegexUtils.java                   # 正则校验工具
    │   │       ├── SystemConstants.java              # 系统常量
    │   │       └── UserHolder.java                   # ThreadLocal 用户持有者
    │   └── resources/
    │       ├── application.yaml                      # 应用配置
    │       ├── db/hmdp.sql                           # 建表+测试数据
    │       └── mapper/VoucherMapper.xml              # 优惠券自定义 SQL
    └── test/java/com/hmdp/
        └── HmDianPingApplicationTests.java          # 空测试类
```

---

## 三、数据库设计（8 张表）

| 表名 | 实体类 | 说明 | 关键字段 |
|---|---|---|---|
| `tb_user` | User | 用户 | id, phone, password, nick_name, icon |
| `tb_user_info` | UserInfo | 用户详情 | user_id(PK), city, fans, followee, gender, birthday, credits, level |
| `tb_shop` | Shop | 商铺 | id, name, type_id, images, area, address, x(经度), y(纬度), avg_price, sold, comments, score |
| `tb_shop_type` | ShopType | 商铺类型 | id, name, icon, sort(排序) |
| `tb_blog` | Blog | 探店笔记 | id, shop_id, user_id, title, images, content, liked, comments |
| `tb_blog_comments` | BlogComments | 笔记评论 | id, user_id, blog_id, parent_id, answer_id, content, liked, status |
| `tb_voucher` | Voucher | 优惠券 | id, shop_id, title, sub_title, rules, pay_value, actual_value, type, status |
| `tb_seckill_voucher` | SeckillVoucher | 秒杀券 | voucher_id(PK 关联tb_voucher), stock, begin_time, end_time |
| `tb_voucher_order` | VoucherOrder | 秒杀订单 | id, user_id, voucher_id, pay_type, status, pay/usetime |
| `tb_follow` | Follow | 关注 | id, user_id, follow_user_id |
| `tb_sign` | (无实体) | 签到记录 | id, user_id, year, month, date, is_backup |

**实体关系**：
- `Voucher` ← 1:1 → `SeckillVoucher`（voucher_id 关联）
- `Voucher` ← 1:N → `VoucherOrder`（秒杀订单）
- `Shop` ← 1:N → `Voucher`（店铺优惠券）
- `User` ← 1:1 → `UserInfo`（user_id 关联）
- `User` ← 1:N → `Blog`（用户探店笔记）
- `User` ← 1:N → `Follow`（关注用户）

---

## 四、功能完成度总览

### ✅ 已完成

| 模块 | 功能 | 实现位置 |
|---|---|---|
| **用户** | 发送短信验证码（存 Redis） | `UserServiceImpl.sendCode()` |
| **用户** | 手机号+验证码登录（存 Redis Hash） | `UserServiceImpl.login()` |
| **用户** | 获取当前登录用户 `/me` | `UserController.me()` |
| **用户** | 查询用户详情 `/info/{id}` | `UserController.info()` |
| **商铺** | 按ID查询（Redis 缓存 + 防穿透） | `ShopServiceImpl.queryById()` |
| **商铺** | 更新商铺（先更DB，再删缓存） | `ShopServiceImpl.update()` |
| **商铺** | 按类型分页查询 | `ShopController.queryShopByType()` |
| **商铺** | 按名称搜索（模糊分页） | `ShopController.queryShopByName()` |
| **商铺类型** | 查询全部类型（Redis 缓存） | `ShopTypeServiceImpl.queryTypeList()` |
| **优惠券** | 新增普通券 | `VoucherController.addVoucher()` |
| **优惠券** | 新增秒杀券（同时写两张表） | `VoucherController.addSeckillVoucher()` |
| **优惠券** | 查店铺优惠券列表（LEFT JOIN） | `VoucherController.queryVoucherOfShop()` |
| **探店笔记** | 发布笔记 | `BlogController.saveBlog()` |
| **探店笔记** | 点赞（liked+1，无去重） | `BlogController.likeBlog()` |
| **探店笔记** | 查我的笔记 | `BlogController.queryMyBlog()` |
| **探店笔记** | 查热门笔记（按点赞排序） | `BlogController.queryHotBlog()` |
| **上传** | 图片上传（本地磁盘） | `UploadController.uploadImage()` |
| **上传** | 图片删除 | `UploadController.deleteBlogImg()` |

### ❌ 未完成/空壳

| 模块 | 缺失功能 | 当前状态 |
|---|---|---|
| **用户** | 登出 `/logout` | 返回 "功能未完成" |
| **秒杀下单** | `VoucherOrderController.seckillVoucher()` | 返回 "功能未完成" |
| **秒杀下单** | 库存扣减、一人一单、异步下单 | 未实现 |
| **关注** | 关注/取关、共同关注、粉丝列表 | Controller/Service 全空 |
| **博客评论** | 发表评论、回复评论、点赞评论 | Controller/Service 全空 |
| **签到** | 用户签到、连续签到统计 | 无任何代码 |
| **附近的商铺** | 按地理位置查询商铺（GEO） | 未实现 |
| **博客推送** | Feed 流推送到粉丝 | 未实现 |
| **点赞排行榜** | 按时间排序的点赞用户列表 | 未实现 |

---

## 五、架构细节

### 5.1 认证流程

```
请求 → RefreshTokenInterceptor（order=0，所有路径）
        ├── 从 Header "authorization" 取 token
        ├── 查 Redis Hash: login:token:{token}
        ├── 反序列化为 UserDTO → 存入 UserHolder (ThreadLocal)
        └── 刷新 token 过期时间（36000分钟）
      → LoginInterceptor（order=1，排除白名单路径）
        ├── 检查 UserHolder 是否有用户
        ├── 无 → 返回 401
        └── 有 → 放行
```

**白名单路径**（不需要登录）：
- `/user/code`、`/user/login`
- `/blog/hot`
- `/shop-type/**`、`/shop/**`
- `/upload/**`、`/voucher/**`

### 5.2 统一响应格式 (Result)

```json
{
  "success": true/false,
  "errorMsg": "错误信息",
  "data": {},
  "total": 100
}
```

### 5.3 Redis 缓存策略

| 数据 | Key | TTL | 策略 |
|---|---|---|---|
| 短信验证码 | `login:code:{phone}` | 2分钟 | 写入 |
| 登录Token | `login:token:{token}` (Hash) | 36000分钟 | 读取+刷新 |
| 商铺详情 | `cache:shop:{id}` | 30分钟 | 查→写，更新时删除 |
| 空商铺（防穿透） | `cache:shop:{id}` → `""` | 2秒 | 空值写入 |
| 商铺类型 | `cache:shopType` | 无TTL ⚠️ | 查→写 |

### 5.4 拦截器执行顺序

```
order=0: RefreshTokenInterceptor (始终通过，只做 ThreadLocal 注入)
order=1: LoginInterceptor (校验登录状态)
```

---

## 六、已知 BUGS ⚠️

| # | 文件:行号 | 问题描述 | 严重程度 |
|---|---|---|---|
| 1 | `ShopServiceImpl.java:53` | `set("cache:shop:","",...)` 缺少 `id`，空值防穿透写入到了错误的 key `cache:shop:` 而非 `cache:shop:{id}` | 🔴 高 |
| 2 | `ShopServiceImpl.java:45` | `shopJson == ""` 使用 `==` 比较字符串，应为 `"".equals(shopJson)` 或 `shopJson.isEmpty()`；且此判断在 `StrUtil.isNotBlank` 之后，永远不会为 true | 🟡 中 |
| 3 | `ShopTypeServiceImpl.java:49` | `set(CACHE_SHOP_TYPE_KEY, ...)` 未设置过期时间，缓存永不过期 | 🟡 中 |
| 4 | `LoginInterceptor.java:14` | `this.stringRedisTemplate = stringRedisTemplate;` 构造器参数赋值给自己（field = field），`stringRedisTemplate` 始终为 null | 🔴 高 |
| 5 | `RefreshTokenInterceptor.java:55` | `afterCompletion()` 未调用 `UserHolder.removeUser()` 清理 ThreadLocal，存在内存泄漏风险 | 🟡 中 |
| 6 | `ShopServiceImpl.java:51` | `shop == null` 时仅写空值缓存，但未 return，继续执行到 `shop != null` 判断，逻辑冗余 | 🟢 低 |

---

## 七、Redis Key 设计（已定义但部分未使用）

```
login:code:{phone}          # 短信验证码
login:token:{token}         # 用户登录 Token (Hash)
cache:shop:{id}             # 商铺缓存
cache:shopType              # 商铺类型列表缓存
lock:shop:{id}              # 商铺缓存互斥锁（已定义，代码中未用）
seckill:stock:{voucherId}   # 秒杀库存（已定义，未使用）
blog:liked:{blogId}         # 点赞集合（已定义，未使用）
feed:{userId}               # 收件箱 Feed 流（已定义，未使用）
shop:geo:{typeId}           # 商铺 Geo 坐标（已定义，未使用）
sign:{userId}:{yyyyMM}      # 签到 BitMap（已定义，未使用）
```

---

## 八、待实现功能的建议实现方向

| 功能 | 建议技术方案 |
|---|---|
| **秒杀下单** | Redis 预减库存 + Lua 脚本原子校验（一人一单）+ 消息队列异步下单 |
| **关注/取关** | Redis Set 存关注列表 + MySQL 持久化 |
| **共同关注** | Redis Set 交集运算 `SINTER` |
| **签到** | Redis BitMap 按位存储月度签到 |
| **附近的商铺** | Redis GEO 按坐标存商铺 + `GEOSEARCH` 半径查询 |
| **博客 Feed 推送** | 基于关注关系的推模式（Redis List / ZSet 时间线） |
| **点赞排行榜** | Redis ZSet 按时间戳排序 |
| **缓存击穿保护** | 互斥锁（`lock:shop:{id}`）或逻辑过期 |
| **登出** | 从 Redis 删除 `login:token:{token}` Key |

---

## 九、配置信息速查

```yaml
# application.yaml
server.port: 8081
spring.datasource: mysql://127.0.0.1:3306/hmdp (root/123456)
spring.redis: 192.168.88.161:6379 (123456)
spring.jackson.default-property-inclusion: non_null
mybatis-plus.type-aliases-package: com.hmdp.entity
logging.level.com.hmdp: debug

# SystemConstants
IMAGE_UPLOAD_DIR: D:\lesson\nginx-1.18.0\html\hmdp\imgs\
DEFAULT_PAGE_SIZE: 5
MAX_PAGE_SIZE: 10
```

---

> **更新日志**：2026-06-15 — 初始版本，基于当前代码全量分析生成。
