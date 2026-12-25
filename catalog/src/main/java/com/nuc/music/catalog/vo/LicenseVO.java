package com.nuc.music.catalog.vo;

import lombok.Data;

/**
 * 曲目授权信息。
 */
@Data
public class LicenseVO {

    /** 授权类型。 */
    private String type;

    /** 授权来源链接。 */
    private String sourceUrl;

    /** 授权说明。 */
    private String note;
}
