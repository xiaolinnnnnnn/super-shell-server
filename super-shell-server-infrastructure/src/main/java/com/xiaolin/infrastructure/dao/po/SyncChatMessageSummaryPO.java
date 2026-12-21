package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 用户数据版本指纹投影：历史消息聚合摘要
 *
 * <p>条数 / 最大ID / 内容总长度，覆盖新增、删除与内容修改。
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SyncChatMessageSummaryPO {

    private Long messageCount;

    private Long maxId;

    private Long totalLength;

}
