package com.nuc.music.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 歌曲-标签关联实体，对应 {@code song_tag}。
 */
@Data
@TableName("song_tag")
public class SongTag implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 歌曲 ID。 */
    private Long songId;

    /** 标签 ID。 */
    private Long tagId;
}
