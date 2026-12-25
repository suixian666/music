package com.nuc.music.auth.vo;


import lombok.Data;

import java.util.List;

@Data
public class LoginVO {

    /** JWT 访问令牌。 */
    private String token;

    /** 用户 ID。 */
    private Long userId;

    /** 登录名。 */
    private String username;

    /** 昵称。 */
    private String nickname;

    /** 头像 URL/key。 */
    private String avatarUrl;

    /** 角色编码列表。 */
    private List<String> roles;

}
