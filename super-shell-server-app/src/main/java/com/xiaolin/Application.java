package com.xiaolin;

import org.springframework.beans.factory.annotation.Configurable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.ansi.AnsiColor;
import org.springframework.boot.ansi.AnsiOutput;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@Configurable
public class Application {

    private static final String STARTED_BANNER = "(๑˃̵ᴗ˂̵) ♡ spuer-shell启动成功 (๑•̀ω•́)";

    public static void main(String[] args) {
        // run 返回时上下文已刷新，ApplicationReadyEvent 中的智能体装配也已执行完毕
        // 透传命令行参数：桌面端验证启动时通过 --server.address/--server.port 指定本机回环地址与空闲端口
        SpringApplication.run(Application.class, args);

        AnsiOutput.setEnabled(AnsiOutput.Enabled.ALWAYS);
        System.out.println(AnsiOutput.toString(AnsiColor.GREEN, STARTED_BANNER));
    }

}
