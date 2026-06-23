package com.hmdp.controller;

import com.hmdp.dto.Result;
import com.hmdp.service.IFollowService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

/**
 * 关注/取关 前端控制器
 */
@RestController
@RequestMapping("/follow")
public class FollowController {

    @Resource
    private IFollowService followService;

    /**
     * 关注 / 取关
     * @param followUserId 要关注的用户 ID
     * @param isFollow     true=关注 / false=取关
     */
    @PutMapping("/{id}/{isFollow}")
    public Result follow(@PathVariable("id") Long followUserId,
                         @PathVariable("isFollow") Boolean isFollow) {
        return followService.follow(followUserId, isFollow);
    }

    /**
     * 是否已关注某用户
     * @param followUserId 目标用户 ID
     */
    @GetMapping("/or/not/{id}")
    public Result isFollowed(@PathVariable("id") Long followUserId) {
        return followService.isFollowed(followUserId);
    }

    /**
     * 查共同关注
     * @param otherUserId 另一个用户的 ID
     */
    @GetMapping("/common/{id}")
    public Result commonFollows(@PathVariable("id") Long otherUserId) {
        return followService.commonFollows(otherUserId);
    }
}
