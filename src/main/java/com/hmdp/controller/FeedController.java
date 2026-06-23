package com.hmdp.controller;

import cn.hutool.core.bean.BeanUtil;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.service.IBlogService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.hmdp.utils.RedisConstants.FEED_KEY;

/**
 * Feed 流（收件箱）前端控制器
 *
 * <h3>推模式</h3>
 * <pre>
 * 发布笔记 → 查粉丝列表 → LPUSH 到每个粉丝的 feed:{粉丝id}
 * 粉丝刷 Feed → LRANGE feed:{我的id} offset offset+5
 * </pre>
 */
@RestController
@RequestMapping("/feed")
public class FeedController {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IBlogService blogService;

    @Resource
    private IUserService userService;

    /**
     * 拉取我的 Feed 流（滚动分页）
     * @param offset 起始位置（上次拉到的最后一个 blogId）
     * @param limit  每页条数（默认 5）
     */
    @GetMapping
    public Result pullFeed(@RequestParam(defaultValue = "0") Integer offset,
                           @RequestParam(defaultValue = "5") Integer limit) {
        UserDTO me = UserHolder.getUser();
        if (me == null) return Result.fail("请先登录");

        String feedKey = FEED_KEY + me.getId();

        // LRANGE feed:{userId} {offset} {offset + limit - 1}
        List<String> blogIds;
        try {
            blogIds = stringRedisTemplate.opsForList()
                    .range(feedKey, offset, offset + limit - 1);
        } catch (Exception e) {
            return Result.ok(Collections.emptyList());
        }

        if (blogIds == null || blogIds.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }

        // 批量查 Blog（按 feed 顺序）
        List<Blog> blogs = new ArrayList<>();
        for (String blogId : blogIds) {
            Blog blog = blogService.getById(Long.valueOf(blogId));
            if (blog != null) {
                // 填充发布者信息
                UserDTO author = BeanUtil.copyProperties(
                        userService.getById(blog.getUserId()), UserDTO.class);
                blog.setName(author.getNickName());
                blog.setIcon(author.getIcon());
                blogs.add(blog);
            }
        }

        return Result.ok(blogs);
    }
}
