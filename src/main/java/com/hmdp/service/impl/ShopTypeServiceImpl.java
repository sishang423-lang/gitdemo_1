package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.CACHE_SHOP_TYPE_KEY;
import static com.hmdp.utils.RedisConstants.CACHE_SHOP_TYPE_LOGICAL_TTL;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Override
    public Result queryTypeList() {
        //redis里查询缓存
        String shoptype = stringRedisTemplate.opsForValue().get(CACHE_SHOP_TYPE_KEY);
        // 2. 判断是否命中
        if(StrUtil.isNotBlank(shoptype)){
            // 3. 命中：JSON 转 List，直接返回
            List<ShopType> TypeList = JSONUtil.toList(shoptype, ShopType.class);
            return Result.ok(TypeList);
        }
        //redis未命中查数据库
        List<ShopType> typelist = query().orderByAsc("sort").list();
        if (typelist == null || typelist.isEmpty()) {
            return Result.fail("未查询到商店类型");
        }
        stringRedisTemplate.opsForValue()
                .set(CACHE_SHOP_TYPE_KEY, JSONUtil.toJsonStr(typelist),
                        CACHE_SHOP_TYPE_LOGICAL_TTL, TimeUnit.MINUTES);
        return Result.ok(typelist);
    }
}
