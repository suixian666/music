package com.nuc.music.auth.service;


import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.nuc.music.auth.dto.LoginDTO;
import com.nuc.music.auth.dto.RegisterDTO;
import com.nuc.music.auth.entity.SysUser;
import com.nuc.music.auth.mapper.SysUserMapper;
import com.nuc.music.auth.util.JWTUtil;
import com.nuc.music.auth.vo.LoginVO;
import com.nuc.music.auth.vo.RegisterVO;
import com.nuc.music.common.exception.BizException;
import com.nuc.music.common.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;


@Service
public class AuthService   {

    @Autowired
    SysUserMapper sysUserMapper;


    @Autowired
    PasswordEncoder passwordEncoder;


    @Autowired
    JWTUtil jwtUtil;


    @Transactional(rollbackFor = Exception.class)
    public RegisterVO register  (RegisterDTO reg){

        Long  count = sysUserMapper.selectCount(
                Wrappers.<SysUser>lambdaQuery()
                        .eq(SysUser::getUsername, reg.getUsername())
        );

        if (count>0){
            throw  new BizException(ErrorCode.CONFLICT,"用户名已存在");
        }


        String password = reg.getPassword();
        String encode = passwordEncoder.encode(password);

        SysUser user = new SysUser();
        user.setUsername(reg.getUsername());
        user.setPasswordHash(encode);
        user.setNickname(reg.getNickname().trim());

        user.setStatus(1);

        sysUserMapper.insert(user);

        Long defaultRoleId = sysUserMapper.selectRoleIdByCode("USER");
        if (defaultRoleId != null) {
            sysUserMapper.insertUserRole(user.getId(), defaultRoleId);
        }

        RegisterVO vos = new RegisterVO(user.getId(), user.getUsername(), user.getNickname());

        return vos;


    }

    public LoginVO login (LoginDTO loginDTO){

        String username = loginDTO.getUsername();

        SysUser user = sysUserMapper.selectByUsername(username);

        if (user == null
                || !passwordEncoder.matches(loginDTO.getPassword(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        if (!Integer.valueOf(1).equals(user.getStatus())) {
            throw new BizException(ErrorCode.FORBIDDEN, "用户已被禁用");
        }

        List<String> roles = sysUserMapper.selectRoleCodes(user.getId());

        LoginVO loginVO = new LoginVO();
        loginVO.setToken(jwtUtil.createToken(user.getId(), user.getUsername(), roles));
        loginVO.setUserId(user.getId());
        loginVO.setUsername(user.getUsername());
        loginVO.setNickname(user.getNickname());
        loginVO.setAvatarUrl(user.getAvatarUrl());
        loginVO.setRoles(roles);
        return loginVO;


    }


}
