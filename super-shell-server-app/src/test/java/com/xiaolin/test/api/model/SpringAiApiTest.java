package com.xiaolin.test.api.model;

import com.xiaolin.test.support.DemoChatModel;
import lombok.extern.slf4j.Slf4j;
import org.junit.Ignore;
import org.springframework.ai.chat.model.ChatModel;

/**
 * Spring AI Test
 * 文档：<a href="https://docs.spring.io/spring-ai/reference/1.0/api/advisors.html">spring ai</a>
 * <p>手动演示脚本：只跑 {@code main}，不参与自动化测试。
 * @author xiaolin
 */
@Ignore("手动演示脚本：只跑 main，不参与自动化测试")
@Slf4j
public class SpringAiApiTest {

    public static void main(String[] args) {
        ChatModel chatModel = DemoChatModel.create("https://apis.itedus.cn", "gpt-4.1", null);

        String call = chatModel.call("hi 你好哇!");

        log.info("测试结果:{}", call);
    }

}
