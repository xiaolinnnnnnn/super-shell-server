package com.xiaolin.domain.sync.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 用户数据版本值对象
 *
 * @author xiaolin
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataVersion {

    /** 全部数据域合并后的总版本 */
    private String revision;

    /** 数据域 → 指纹 */
    private Map<String, String> sections;

}
