package com.nuc.music.catalog.vo;

import lombok.Data;

/**
 * 歌曲里的歌手简要信息。
 */
@Data
public class ArtistBriefVO {

    /** 歌手 ID。 */
    private Long id;

    /** 歌手名。 */
    private String name;

    /** 角色：MAIN / FEAT。 */
    private String role;
}
