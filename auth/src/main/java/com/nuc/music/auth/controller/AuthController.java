package com.nuc.music.auth.controller;


import com.nuc.music.auth.dto.LoginDTO;
import com.nuc.music.auth.dto.RegisterDTO;
import com.nuc.music.auth.service.AuthService;
import com.nuc.music.auth.vo.LoginVO;
import com.nuc.music.auth.vo.RegisterVO;
import com.nuc.music.common.response.ApiResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


@RequestMapping("/api/auth")
@RestController
public class AuthController {

    @Autowired
    AuthService authService;

    @PostMapping("/register")
    public ApiResponse  register (@RequestBody RegisterDTO registerDTO){

        RegisterVO registerVO = authService.register(registerDTO);


        return  ApiResponse.success(registerVO);

    }

    @PostMapping("/login")
    public  ApiResponse login (@RequestBody LoginDTO loginDTO){
        LoginVO login = authService.login(loginDTO);

        return ApiResponse.success(login);
    }
}
