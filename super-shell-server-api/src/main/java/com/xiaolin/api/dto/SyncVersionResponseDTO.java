package com.xiaolin.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Map;

/**
 * 用户数据版本响应（分域指纹）
 *
 * <p>前端定时比对各分区指纹，只刷新发生变化的数据域，
 * 用于实现 Agent / 模型 / 历史会话 / SSH 配置等数据的热更新。
 *
 * @author xiaolin
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SyncVersionResponseDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 全部数据域合并后的总版本 */
    private String revision;

    /** 数据域 → 指纹（user / ssh / models / agents / sessions / messages） */
    private Map<String, String> sections;

}
