package com.nuc.music.auth.dto;


import lombok.Data;

@Data
public class RegisterDTO {

    //用户名
    String  username;

    //密码
    String password;

    //昵称
    String nickname;

    //邮箱
    String email;
}
