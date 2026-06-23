package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.Follow;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

/**
 * 关注服务接口
 */
public interface IFollowService extends IService<Follow> {

    /** 关注/取关 */
    Result follow(Long followUserId, Boolean isFollow);

    /** 是否已关注 */
    Result isFollowed(Long followUserId);

    /** 共同关注 */
    Result commonFollows(Long otherUserId);
}
