package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.FollowMapper;
import com.hmdp.service.IFollowService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.FANS_KEY;
import static com.hmdp.utils.RedisConstants.FOLLOW_KEY;

/**
 * 关注服务 — Redis Set + MySQL 双写
 *
 * <h3>Redis 数据结构</h3>
 * <pre>
 * follow:{userId} = Set&lt;followUserId&gt;   ← 我关注了谁
 * SADD / SREM 实时维护
 * SINTER 求交集 = 共同关注
 * </pre>
 *
 * <h3>写策略</h3>
 * 先写 MySQL（持久化），再写 Redis（加速查询）。
 * Redis 写失败不影响业务——持久化在 MySQL，Redis 只是缓存加速器。
 */
@Service
public class FollowServiceImpl
        extends ServiceImpl<FollowMapper, Follow>
        implements IFollowService {

    private static final org.slf4j.Logger logger =
            org.slf4j.LoggerFactory.getLogger(FollowServiceImpl.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IUserService userService;

    // ════════════════════════════════════════════════════════════════
    // 关注 / 取关
    // ════════════════════════════════════════════════════════════════
    @Override
    @Transactional
    public Result follow(Long followUserId, Boolean isFollow) {
        // 1. 当前登录用户
        UserDTO me = UserHolder.getUser();
        if (me == null) return Result.fail("请先登录");
        Long userId = me.getId();

        // 2. 不能关注自己
        if (userId.equals(followUserId)) {
            return Result.fail("不能关注自己");
        }

        String followKey = FOLLOW_KEY + userId;

        if (Boolean.TRUE.equals(isFollow)) {
            // ────── 关注 ──────
            // 2. 写 MySQL（持久化）
            Follow follow = new Follow();
            follow.setUserId(userId);
            follow.setFollowUserId(followUserId);
            follow.setCreateTime(LocalDateTime.now());

            // 唯一约束去重
            LambdaQueryWrapper<Follow> wrapper = new LambdaQueryWrapper<Follow>()
                    .eq(Follow::getUserId, userId)
                    .eq(Follow::getFollowUserId, followUserId);
            if (count(wrapper) > 0) {
                return Result.fail("已关注");
            }
            save(follow);

            // 3. 写 Redis Set（加速查询）
            try {
                stringRedisTemplate.opsForSet().add(followKey, followUserId.toString());
                // 4. 粉丝集合（Feed 推送用：followUserId 多了一个粉丝 userId）
                stringRedisTemplate.opsForSet().add(FANS_KEY + followUserId, userId.toString());
            } catch (Exception e) {
                logger.error("[关注] Redis SADD 失败 userId={} followUserId={}", userId, followUserId, e);
            }

        } else {
            // ────── 取关 ──────
            // 2. 删 MySQL
            LambdaQueryWrapper<Follow> wrapper = new LambdaQueryWrapper<Follow>()
                    .eq(Follow::getUserId, userId)
                    .eq(Follow::getFollowUserId, followUserId);
            remove(wrapper);

            // 3. 删 Redis
            try {
                stringRedisTemplate.opsForSet().remove(followKey, followUserId.toString());
                stringRedisTemplate.opsForSet().remove(FANS_KEY + followUserId, userId.toString());
            } catch (Exception e) {
                logger.error("[关注] Redis SREM 失败 userId={} followUserId={}", userId, followUserId, e);
            }
        }

        return Result.ok();
    }

    // ════════════════════════════════════════════════════════════════
    // 是否已关注（3.2）
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result isFollowed(Long followUserId) {
        UserDTO me = UserHolder.getUser();
        if (me == null) return Result.fail("请先登录");

        String followKey = FOLLOW_KEY + me.getId();
        Boolean isMember;
        try {
            isMember = stringRedisTemplate.opsForSet().isMember(followKey, followUserId.toString());
        } catch (Exception e) {
            // Redis 挂了 → 降级查 MySQL
            logger.error("[关注] Redis SISMEMBER 失败，降级查 MySQL", e);
            LambdaQueryWrapper<Follow> wrapper = new LambdaQueryWrapper<Follow>()
                    .eq(Follow::getUserId, me.getId())
                    .eq(Follow::getFollowUserId, followUserId);
            isMember = count(wrapper) > 0;
        }

        return Result.ok(isMember);
    }

    // ════════════════════════════════════════════════════════════════
    // 共同关注（3.3）— SINTER 求交集
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result commonFollows(Long otherUserId) {
        UserDTO me = UserHolder.getUser();
        if (me == null) return Result.fail("请先登录");

        String myKey = FOLLOW_KEY + me.getId();
        String otherKey = FOLLOW_KEY + otherUserId;

        Set<String> common;
        try {
            // ★ SINTER：一句话求交集
            common = stringRedisTemplate.opsForSet().intersect(myKey, otherKey);
        } catch (Exception e) {
            logger.error("[关注] Redis SINTER 失败", e);
            return Result.ok(Collections.emptyList());
        }

        if (common == null || common.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }

        // 查出共同关注的用户信息
        List<Long> ids = common.stream().map(Long::valueOf).collect(Collectors.toList());
        List<User> users = userService.listByIds(ids);
        List<UserDTO> userDTOs = users.stream()
                .map(u -> BeanUtil.copyProperties(u, UserDTO.class))
                .collect(Collectors.toList());

        return Result.ok(userDTOs);
    }
}
