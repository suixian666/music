package com.nuc.music.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 歌曲-歌手关联实体，对应 {@code song_artist}。
 */
@Data
@TableName("song_artist")
public class SongArtist implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 歌曲 ID。 */
    private Long songId;

    /** 歌手 ID。 */
    private Long artistId;

    /** 角色：MAIN 主唱 / FEAT 合作。 */
    private String role;

    /** 创建时间。 */
    private LocalDateTime createdAt;
}
