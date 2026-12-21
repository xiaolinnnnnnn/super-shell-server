package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户数据版本指纹投影：历史会话（对应 chat_session 表部分字段）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SyncChatSessionPO {

    private String id;

    private String agentId;

    private String title;

    private Integer messageCount;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

}
