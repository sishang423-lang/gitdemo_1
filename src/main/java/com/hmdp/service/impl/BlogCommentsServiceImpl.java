package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.BlogComments;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogCommentsMapper;
import com.hmdp.service.IBlogCommentsService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.BLOG_LIKED_KEY;

/**
 * 评论服务 — 嵌套回复 + 点赞
 *
 * <h3>嵌套结构</h3>
 * <pre>
 * parent_id = 0  → 一级评论
 * parent_id ≠ 0  → 回复（挂在某条一级评论下）
 * answer_id      → 被回复的具体评论 ID
 * </pre>
 *
 * <h3>点赞</h3>
 * Redis ZSet：comment:liked:{commentId}
 *   member = userId, score = timestamp
 */
@Service
public class BlogCommentsServiceImpl
        extends ServiceImpl<BlogCommentsMapper, BlogComments>
        implements IBlogCommentsService {

    private static final org.slf4j.Logger logger =
            org.slf4j.LoggerFactory.getLogger(BlogCommentsServiceImpl.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IUserService userService;

    /** 评论点赞 ZSet key */
    private static final String COMMENT_LIKED_KEY = "comment:liked:";

    // ════════════════════════════════════════════════════════════════
    // 4.1 发表评论/回复
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result saveComment(BlogComments comment) {
        UserDTO me = UserHolder.getUser();
        if (me == null) return Result.fail("请先登录");

        comment.setUserId(me.getId());
        comment.setCreateTime(LocalDateTime.now());
        comment.setLiked(0);

        // parent_id 为空 → 一级评论
        if (comment.getParentId() == null) {
            comment.setParentId(0L);
            comment.setAnswerId(0L);
        }

        save(comment);
        return Result.ok(comment.getId());
    }

    // ════════════════════════════════════════════════════════════════
    // 查评论列表（带用户信息 + 嵌套结构 + 点赞标记）
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result queryComments(Long blogId) {
        // 查所有评论，按时间排序
        List<BlogComments> all = query()
                .eq("blog_id", blogId)
                .orderByAsc("create_time")
                .list();

        if (all.isEmpty()) return Result.ok(Collections.emptyList());

        // 查出所有评论者的用户信息
        Set<Long> userIds = all.stream()
                .map(BlogComments::getUserId)
                .collect(Collectors.toSet());
        Map<Long, UserDTO> userMap = new HashMap<>();
        userService.listByIds(userIds).forEach(u ->
                userMap.put(u.getId(), BeanUtil.copyProperties(u, UserDTO.class))
        );

        // 填充用户信息 + 是否已点赞
        UserDTO me = UserHolder.getUser();
        all.forEach(c -> {
            c.setContent(userMap.get(c.getUserId()) != null
                    ? userMap.get(c.getUserId()).getNickName() + ": " + c.getContent()
                    : "用户" + c.getUserId() + ": " + c.getContent());
            // 点赞标记
            if (me != null) {
                Double score = null;
                try {
                    score = stringRedisTemplate.opsForZSet()
                            .score(COMMENT_LIKED_KEY + c.getId(), me.getId().toString());
                } catch (Exception ignored) {}
                c.setLiked(score != null ? 1 : 0); // 借用 liked 字段回传是否已点赞（1=已点，0=未点）
            }
        });

        return Result.ok(all);
    }

    // ════════════════════════════════════════════════════════════════
    // 4.2 评论点赞
    // ════════════════════════════════════════════════════════════════
    @Override
    public Result likeComment(Long commentId) {
        UserDTO me = UserHolder.getUser();
        if (me == null) return Result.fail("请先登录");
        Long userId = me.getId();

        String likedKey = COMMENT_LIKED_KEY + commentId;

        // ZSCORE 判重
        Double score;
        try {
            score = stringRedisTemplate.opsForZSet().score(likedKey, userId.toString());
        } catch (Exception e) {
            return Result.fail("系统繁忙");
        }

        if (score == null) {
            // 点赞
            stringRedisTemplate.opsForZSet()
                    .add(likedKey, userId.toString(), System.currentTimeMillis());
            update().setSql("liked = liked + 1").eq("id", commentId).update();
        } else {
            // 取消
            stringRedisTemplate.opsForZSet()
                    .remove(likedKey, userId.toString());
            update().setSql("liked = liked - 1").eq("id", commentId).update();
        }

        return Result.ok();
    }
}
