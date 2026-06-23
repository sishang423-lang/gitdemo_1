package com.hmdp.service.impl;

import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class UserSignServer {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    public Result sign() {
        // 1. 当前用户
        UserDTO user = UserHolder.getUser();
        if (user == null) return Result.fail("请先登录");
        Long userId = user.getId();

        // 2. 今天日期
        LocalDate today = LocalDate.now();
        String key = "sign:" + userId + ":" + today.format(DateTimeFormatter.ofPattern("yyyyMM"));
        int dayOfMonth = today.getDayOfMonth();

        // 3. 查今天签没签
        Boolean signed = stringRedisTemplate.opsForValue().getBit(key, dayOfMonth);
        if (Boolean.TRUE.equals(signed)) {
            return Result.fail("今天已签到");
        }

        // 4. 签到
        stringRedisTemplate.opsForValue().setBit(key, dayOfMonth, true);
        return Result.ok();
    }

    public Result status() {
        UserDTO user = UserHolder.getUser();
        if (user == null) return Result.fail("请先登录");
        Long userId = user.getId();

        LocalDate today = LocalDate.now();
        String key = "sign:" + userId + ":" + today.format(DateTimeFormatter.ofPattern("yyyyMM"));
        int dayOfMonth = today.getDayOfMonth();

        // 1. 今天签没签
        Boolean signed = stringRedisTemplate.opsForValue().getBit(key, dayOfMonth);

        // 2. 本月签到天数
        Long count = stringRedisTemplate.execute(
                (org.springframework.data.redis.core.RedisCallback<Long>) connection ->
                        connection.bitCount(key.getBytes())
        );  // BITCOUNT

        // 3. 连续签到天数
        int continuous = 0;
        // BITFIELD sign:1:202606 GET u{dayOfMonth} 0
        List<Long> result = stringRedisTemplate.opsForValue()
                .bitField(key,
                        BitFieldSubCommands.create()
                                .get(BitFieldSubCommands.BitFieldType.unsigned(dayOfMonth))
                                .valueAt(0));
        if (result != null && !result.isEmpty() && result.get(0) != null) {
            long num = result.get(0);
            // 从最低位开始数连续 1 的个数
            while ((num & 1) == 1) {
                continuous++;
                num >>>= 1;
            }
        }

        // 4. 返回
        Map<String, Object> data = new HashMap<>();
        data.put("today", Boolean.TRUE.equals(signed));
        data.put("continuous", continuous);
        data.put("monthCount", count == null ? 0 : count.intValue());
        return Result.ok(data);
    }
}
