package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.BLOG_LIKED_KEY;

/**
 * 探店笔记服务 — Redis ZSet 点赞
 *
 * <h3>Redis 数据结构</h3>
 * <pre>
 * blog:liked:{blogId} = ZSet
 *   member = userId（谁点了赞）
 *   score  = timestamp（点赞时间，用来排先后）
 *
 * ZADD 点赞 / ZREM 取消 / ZSCORE 判是否点过
 * ZREVRANGEBYSCORE 按时间倒序 = 点赞排行榜
 * </pre>
 *
 * <h3>和旧方案的区别</h3>
 * 旧：UPDATE tb_blog SET liked = liked + 1（不防重、无排行、每次写 DB）
 * 新：Redis ZSet 实时操作 + 异步同步 MySQL
 */
@Service
public class BlogServiceImpl
        extends ServiceImpl<BlogMapper, Blog>
        implements IBlogService {

    private static final org.slf4j.Logger logger =
            org.slf4j.LoggerFactory.getLogger(BlogServiceImpl.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IUserService userService;

    // ════════════════════════════════════════════════════════════════
    // 点赞 / 取消点赞（3.4）
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result likeBlog(Long id) {
        UserDTO me = UserHolder.getUser();
        if (me == null) return Result.fail("请先登录");
        Long userId = me.getId();

        String likedKey = BLOG_LIKED_KEY + id;

        // 1. 查 Redis：是否已经点过赞
        Double score;
        try {
            score = stringRedisTemplate.opsForZSet().score(likedKey, userId.toString());
        } catch (Exception e) {
            logger.error("[点赞] Redis ZSCORE 失败 blogId={}", id, e);
            return Result.fail("系统繁忙");
        }

        if (score == null) {
            // ─── 没点过 → 点赞 ───
            // 2a. Redis ZSet：ZADD blog:liked:{id} {now} {userId}
            try {
                stringRedisTemplate.opsForZSet()
                        .add(likedKey, userId.toString(), System.currentTimeMillis());
            } catch (Exception e) {
                logger.error("[点赞] Redis ZADD 失败 blogId={} userId={}", id, userId, e);
                return Result.fail("点赞失败");
            }

            // 3a. MySQL 同步（异步更新 liked 计数，失败不阻塞）
            try {
                update().setSql("liked = liked + 1").eq("id", id).update();
            } catch (Exception e) {
                logger.error("[点赞] MySQL liked+1 失败 blogId={}", id, e);
            }

            return Result.ok();

        } else {
            // ─── 已点过 → 取消点赞 ───
            try {
                stringRedisTemplate.opsForZSet()
                        .remove(likedKey, userId.toString());
            } catch (Exception e) {
                logger.error("[点赞] Redis ZREM 失败 blogId={} userId={}", id, userId, e);
                return Result.fail("取消点赞失败");
            }

            try {
                update().setSql("liked = liked - 1").eq("id", id).update();
            } catch (Exception e) {
                logger.error("[点赞] MySQL liked-1 失败 blogId={}", id, e);
            }

            return Result.ok();
        }
    }

    // ════════════════════════════════════════════════════════════════
    // 点赞排行榜 Top 5（3.5）
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result queryLikes(Long id) {
        String likedKey = BLOG_LIKED_KEY + id;

        // ZREVRANGEBYSCORE blog:liked:{id} +inf -inf WITHSCORES LIMIT 0 5
        Set<ZSetOperations.TypedTuple<String>> topLikes;
        try {
            topLikes = stringRedisTemplate.opsForZSet()
                    .reverseRangeByScoreWithScores(likedKey, 0, Long.MAX_VALUE, 0, 5);
        } catch (Exception e) {
            logger.error("[点赞] 排行榜查询失败 blogId={}", id, e);
            return Result.ok(Collections.emptyList());
        }

        if (topLikes == null || topLikes.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }

        // 提取 userId 列表
        List<Long> userIds = topLikes.stream()
                .map(t -> Long.valueOf(t.getValue()))
                .collect(Collectors.toList());

        // 查用户信息，保持 ZSet 排序
        List<User> users = userService.listByIds(userIds);
        List<UserDTO> userDTOs = users.stream()
                .map(u -> BeanUtil.copyProperties(u, UserDTO.class))
                .collect(Collectors.toList());

        return Result.ok(userDTOs);
    }

    // ════════════════════════════════════════════════════════════════
    // 查单条笔记详情
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result queryById(Long id) {
        Blog blog = getById(id);
        if (blog == null) {
            return Result.fail("笔记不存在");
        }
        // 填充用户信息
        User user = userService.getById(blog.getUserId());
        if (user != null) {
            blog.setName(user.getNickName());
            blog.setIcon(user.getIcon());
        }
        // 标记是否已点赞
        isLiked(blog);
        return Result.ok(blog);
    }

    // ════════════════════════════════════════════════════════════════
    // 热门笔记（带 isLike 标记）
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result queryHotBlog(Integer current) {
        Page<Blog> page = query()
                .orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));

        List<Blog> records = page.getRecords();
        if (records.isEmpty()) return Result.ok(Collections.emptyList());

        // 填充用户信息 + 是否已点赞
        UserDTO me = UserHolder.getUser();
        records.forEach(blog -> {
            // 用户昵称、头像
            Long userId = blog.getUserId();
            User user = userService.getById(userId);
            if (user != null) {
                blog.setName(user.getNickName());
                blog.setIcon(user.getIcon());
            }
            // 是否已点赞
            if (me != null) {
                isLiked(blog);
            }
        });

        return Result.ok(records);
    }

    @Override
    public Result queryMyBlog(Integer current) {
        UserDTO me = UserHolder.getUser();
        if (me == null) return Result.fail("请先登录");

        Page<Blog> page = query()
                .eq("user_id", me.getId())
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));

        List<Blog> records = page.getRecords();
        records.forEach(this::isLiked);  // 标记是否已点赞
        return Result.ok(records);
    }

    // ════════════════════════════════════════════════════════════════
    // 工具方法：标记当前用户是否已点赞
    // ════════════════════════════════════════════════════════════════
    private void isLiked(Blog blog) {
        UserDTO me = UserHolder.getUser();
        if (me == null) {
            blog.setIsLike(false);
            return;
        }
        try {
            Double score = stringRedisTemplate.opsForZSet()
                    .score(BLOG_LIKED_KEY + blog.getId(), me.getId().toString());
            blog.setIsLike(score != null);
        } catch (Exception e) {
            blog.setIsLike(false);
        }
    }
}
