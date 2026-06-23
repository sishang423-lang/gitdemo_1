package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.Blog;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

/**
 * 探店笔记服务接口
 */
public interface IBlogService extends IService<Blog> {

    /** 点赞/取消点赞 */
    Result likeBlog(Long id);

    /** 查点赞排行榜（Top N 用户按时间排序） */
    Result queryLikes(Long id);

    /** 查热门笔记（带 isLike 标记） */
    Result queryHotBlog(Integer current);

    /** 查单条笔记详情 */
    Result queryById(Long id);

    /** 查我的笔记 */
    Result queryMyBlog(Integer current);
}
