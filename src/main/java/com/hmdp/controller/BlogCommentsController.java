package com.hmdp.controller;

import com.hmdp.dto.Result;
import com.hmdp.entity.BlogComments;
import com.hmdp.service.IBlogCommentsService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

/**
 * 评论 前端控制器
 */
@RestController
@RequestMapping("/blog-comments")
public class BlogCommentsController {

    @Resource
    private IBlogCommentsService commentsService;

    /** 发表评论/回复 */
    @PostMapping
    public Result saveComment(@RequestBody BlogComments comment) {
        return commentsService.saveComment(comment);
    }

    /** 查某篇笔记的所有评论 */
    @GetMapping("/{blogId}")
    public Result queryComments(@PathVariable Long blogId) {
        return commentsService.queryComments(blogId);
    }

    /** 评论点赞 */
    @PutMapping("/like/{id}")
    public Result likeComment(@PathVariable("id") Long commentId) {
        return commentsService.likeComment(commentId);
    }
}
