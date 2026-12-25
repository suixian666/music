package com.nuc.music.catalog.dto;

import lombok.Data;

/**
 * 歌曲关联歌手入参。
 */
@Data
public class SongArtistDTO {

    /** 歌手 ID。 */
    private Long artistId;

    /** 角色：默认 MAIN。 */
    private String role = "MAIN";
}
