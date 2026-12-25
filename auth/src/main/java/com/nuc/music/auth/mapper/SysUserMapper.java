package com.nuc.music.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.nuc.music.auth.entity.SysUser;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;


public interface SysUserMapper extends BaseMapper<SysUser> {

    @Select("select * from music_auth.sys_user where username = #{username}")
    SysUser selectByUsername(String username);

    /** 查询用户的角色编码列表。 */
    @Select("""
            SELECT r.role_code
            FROM music_auth.sys_role r
            JOIN music_auth.sys_user_role ur ON ur.role_id = r.id
            WHERE ur.user_id = #{userId}
            """)
    List<String> selectRoleCodes(@Param("userId") Long userId);

    /** 按角色编码查角色 ID。 */
    @Select("select id from music_auth.sys_role where role_code = #{roleCode}")
    Long selectRoleIdByCode(@Param("roleCode") String roleCode);

    /** 绑定用户角色，重复绑定忽略。 */
    @Insert("insert ignore into music_auth.sys_user_role(user_id, role_id) values(#{userId}, #{roleId})")
    int insertUserRole(@Param("userId") Long userId, @Param("roleId") Long roleId);
}
