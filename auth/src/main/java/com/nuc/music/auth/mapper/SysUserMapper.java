package com.nuc.music.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.nuc.music.auth.entity.SysUser;
import org.apache.ibatis.annotations.Select;


public interface SysUserMapper extends BaseMapper<SysUser> {

    @Select("select * from music_auth.sys_user where username = #{username}")
    SysUser selectByUsername(String username);
}
