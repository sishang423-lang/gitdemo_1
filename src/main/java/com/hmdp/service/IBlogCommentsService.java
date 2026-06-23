package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.BlogComments;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * 博客评论服务接口
 */
public interface IBlogCommentsService extends IService<BlogComments> {

    /** 发表评论/回复 */
    Result saveComment(BlogComments comment);

    /** 查某篇笔记的全部评论 */
    Result queryComments(Long blogId);

    /** 评论点赞 */
    Result likeComment(Long commentId);
}
