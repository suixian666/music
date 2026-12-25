package com.nuc.music.catalog.vo;

import lombok.Data;

/**
 * 歌曲里的标签简要信息。
 */
@Data
public class TagBriefVO {

    /** 标签 ID。 */
    private Long id;

    /** 名称。 */
    private String name;

    /** 类型：GENRE / LANGUAGE / SCENE。 */
    private String type;
}
