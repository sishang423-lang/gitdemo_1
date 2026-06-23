package com.hmdp.controller;

import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.service.IBlogService;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.Set;

import static com.hmdp.utils.RedisConstants.FANS_KEY;
import static com.hmdp.utils.RedisConstants.FEED_KEY;

/**
 * 探店笔记 前端控制器
 */
@RestController
@RequestMapping("/blog")
public class BlogController {

    @Resource
    private IBlogService blogService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /** 发布笔记 + Feed 推流 */
    @PostMapping
    public Result saveBlog(@RequestBody Blog blog) {
        UserDTO user = UserHolder.getUser();
        blog.setUserId(user.getId());
        blogService.save(blog);

        // ★ Feed 推送：查粉丝列表 → LPUSH 到每个粉丝的收件箱
        pushFeed(blog);

        return Result.ok(blog.getId());
    }

    /** 推送到粉丝收件箱 */
    private void pushFeed(Blog blog) {
        try {
            Set<String> fans = stringRedisTemplate.opsForSet()
                    .members(FANS_KEY + blog.getUserId());
            if (fans == null || fans.isEmpty()) return;

            String blogIdStr = blog.getId().toString();
            for (String fanId : fans) {
                String feedKey = FEED_KEY + fanId;
                stringRedisTemplate.opsForList().leftPush(feedKey, blogIdStr);
                // 只保留最新 1000 条
                stringRedisTemplate.opsForList().trim(feedKey, 0, 999);
            }
        } catch (Exception e) {
            // Feed 推送失败不影响发笔记成功
        }
    }

    /** 点赞 / 取消点赞 */
    @PutMapping("/like/{id}")
    public Result likeBlog(@PathVariable("id") Long id) {
        return blogService.likeBlog(id);
    }

    /** 点赞排行榜 Top 5 */
    @GetMapping("/likes/{id}")
    public Result queryLikes(@PathVariable("id") Long id) {
        return blogService.queryLikes(id);
    }

    /** 我的笔记 */
    @GetMapping("/of/me")
    public Result queryMyBlog(@RequestParam(value = "current", defaultValue = "1") Integer current) {
        return blogService.queryMyBlog(current);
    }

    /** 热门笔记 */
    @GetMapping("/hot")
    public Result queryHotBlog(@RequestParam(value = "current", defaultValue = "1") Integer current) {
        return blogService.queryHotBlog(current);
    }

    /** 查单条笔记详情 */
    @GetMapping("/{id}")
    public Result queryById(@PathVariable("id") Long id) {
        return blogService.queryById(id);
    }
}
