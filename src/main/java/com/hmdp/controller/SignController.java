package com.hmdp.controller;

import com.hmdp.dto.Result;
import com.hmdp.service.impl.UserSignServer;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

@RestController
@RequestMapping("/sign")
public class SignController {

    @Resource
    private UserSignServer userSignServer;

    @PostMapping
    public Result sign() {
        return userSignServer.sign();
    }

    @GetMapping("/status")
    public Result status() {
        return userSignServer.status();
    }
}
