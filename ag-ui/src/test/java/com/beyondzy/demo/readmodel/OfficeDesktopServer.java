package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.agui.impl.AguiServiceImpl;
import com.beyondzy.demo.config.chat.*;
import com.beyondzy.demo.session.ChatSessions;
import com.beyondzy.demo.session.OfficeExcelIntegrationTest;
import com.beyondzy.demo.support.*;
import com.beyondzy.demo.web.agui.AguiController;
import com.beyondzy.demo.web.chat.*;
import com.beyondzy.demo.web.readmodel.ReadModelController;
import java.nio.file.*;
import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.web.bind.annotation.*;
import static org.mockito.Mockito.when;

/** 一次启动仅跑一个四轮用例。固定测试身份和独立 H2，不扫描生产组件。 */
public final class OfficeDesktopServer {
    @EnableAutoConfiguration
    @Import({ChatController.class, ChatFileController.class, OpenUiCapabilitiesController.class,
            ReadModelController.class, AguiController.class, AguiServiceImpl.class,
            ReadModelTestServer.TestAuth.class, Samples.class})
    static class Config {
        @Bean(destroyMethod = "close") ChatFileFixture fixture() throws Exception {
            var root = Files.createTempDirectory("office-desktop-");
            System.setProperty("agentscope.state.home", root.resolve("state").toString());
            var fixture = new ChatFileFixture(Files.createDirectory(root.resolve("files")));
            when(fixture.clock.millis()).thenAnswer(invocation -> System.currentTimeMillis());
            return fixture;
        }
        @Bean javax.sql.DataSource dataSource(ChatFileFixture f) { return f.db.jdbc.getDataSource(); }
        @Bean com.beyondzy.demo.service.chat.ChatFileService files(ChatFileFixture f) { return f.files; }
        @Bean org.springframework.security.web.server.SecurityWebFilterChain testSecurity(
                org.springframework.security.config.web.server.ServerHttpSecurity http) {
            return new ReadModelTestServer.Config().testSecurity(http);
        }
        @Bean org.springframework.web.server.WebFilter testIdentity() {
            return new ReadModelTestServer.Config().testIdentity();
        }
        @Bean(destroyMethod = "close") ChatSessions sessions(ChatFileFixture f) {
            var office = new OfficeSandboxFactory(new ChatFileSettings(true, true, f.root, System.getenv("OFFICE_TEST_IMAGE")),
                    f.files, f.db.agentSessions, f.users);
            return new ChatSessions(f.root.resolveSibling("logs"), OfficeExcelIntegrationTest.desktopModel(), null,
                    "1", f.db.display, f.db.readModels, f.db.agentSessions, List.of(), null, f.users, null, null,
                    100, ChatTestDatabase.openUiPolicy(), HtmlUiPolicy.disabled(), null, f.files, office);
        }
    }

    @RestController
    static class Samples {
        @GetMapping("/api/test/sheet/{id}")
        byte[] sample(@PathVariable int id) {
            return id == 1 ? ChatFileFixture.departmentSheet(100, 150, 80) : ChatFileFixture.departmentSheet(50, -20);
        }
    }

    public static void main(String[] args) {
        new SpringApplication(Config.class).run("--server.port=18089", "--server.address=127.0.0.1",
                "--spring.main.web-application-type=reactive", "--spring.main.banner-mode=off");
    }
}
