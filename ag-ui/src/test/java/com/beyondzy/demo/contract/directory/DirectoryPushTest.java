package com.beyondzy.demo.contract.directory;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

class DirectoryPushTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void acceptsMultiplePostsAndStringIdsWithoutLosingPrecision() throws Exception {
        var push =
                json.readValue(
                        payload(
                                """
,"posts":[
  {"postId":"9007199254740995","postCode":"DEV","postName":"研发工程师"},
  {"postId":"302","postCode":"LEAD","postName":"项目负责人"}
]
"""),
                        DirectoryPush.class);
        assertEquals(9007199254740995L, push.users().getFirst().posts().getFirst().postId());
        assertEquals(2, push.users().getFirst().posts().size());
        var history = json.readTree(json.writeValueAsString(push));
        assertEquals(
                "项目负责人",
                history.path("users").get(0).path("posts").get(1).path("postName").asText());
        assertFalse(history.path("users").get(0).has("phonenumber"));
    }

    @Test
    void legacyOmittedNullAndEmptyPostsAllMeanEmptySnapshot() throws Exception {
        for (String posts : List.of("", ",\"posts\":null", ",\"posts\":[]")) {
            assertTrue(
                    json.readValue(payload(posts), DirectoryPush.class)
                            .users()
                            .getFirst()
                            .posts()
                            .isEmpty());
        }
    }

    @Test
    void rejectsInvalidPostsBeforeApplyingAnyRecords() {
        var invalid =
                java.util.Arrays.asList(
                        (DirectoryPush.Post) null,
                        new DirectoryPush.Post(null, "DEV", "研发"),
                        new DirectoryPush.Post(0L, "DEV", "研发"),
                        new DirectoryPush.Post(-1L, "DEV", "研发"),
                        new DirectoryPush.Post(1L, " ", "研发"),
                        new DirectoryPush.Post(1L, "a".repeat(65), "研发"),
                        new DirectoryPush.Post(1L, "DEV", null),
                        new DirectoryPush.Post(1L, "DEV", " "),
                        new DirectoryPush.Post(1L, "DEV", "岗".repeat(51)));
        for (var post : invalid) {
            var error =
                    assertThrows(
                            ResponseStatusException.class,
                            () -> push(java.util.Arrays.asList(post)));
            assertEquals(400, error.getStatusCode().value());
        }
        var post = new DirectoryPush.Post(1L, "DEV", "研发");
        assertThrows(ResponseStatusException.class, () -> push(List.of(post, post)));
    }

    @Test
    void acceptsSourceFieldLengthBoundaries() {
        var push =
                push(
                        List.of(
                                new DirectoryPush.Post(
                                        Long.MAX_VALUE, "a".repeat(64), "岗".repeat(50))));
        assertEquals(Long.MAX_VALUE, push.users().getFirst().posts().getFirst().postId());
    }

    @Test
    void minimalDeleteStillNeedsNoProfileOrPosts() throws Exception {
        var push =
                json.readValue(
                        """
                        {"users":[{"userId":"1","version":"2","delFlag":"2"}]}
                        """,
                        DirectoryPush.class);
        assertTrue(push.users().getFirst().deleted());
        assertTrue(push.users().getFirst().posts().isEmpty());
    }

    @Test
    void acceptsOptionalProfileAndRejectsInvalidGroups() throws Exception {
        var push =
                json.readValue(
                        payload(
                                ",\"employeeNo\":\"HZ-001\",\"employmentStatus\":\"在职\",\"groups\":[\"项目组\"]"),
                        DirectoryPush.class);
        assertEquals("HZ-001", push.users().getFirst().employeeNo());
        assertEquals(List.of("项目组"), push.users().getFirst().groups());
        for (String extra :
                List.of(
                        ",\"groups\":[null]",
                        ",\"groups\":[\"重复\",\"重复\"]",
                        ",\"employeeNo\":\"" + "x".repeat(65) + "\""))
            assertThrows(
                    Exception.class, () -> json.readValue(payload(extra), DirectoryPush.class));
    }

    private DirectoryPush push(List<DirectoryPush.Post> posts) {
        return new DirectoryPush(
                List.of(),
                List.of(
                        new DirectoryPush.Member(
                                1L,
                                1L,
                                "0",
                                null,
                                "tester",
                                "测试成员",
                                null,
                                "0",
                                "19900000301",
                                posts)));
    }

    private String payload(String extra) {
        return """
               {"users":[{"userId":"1","version":"1","delFlag":"0","userName":"tester",
               "nickName":"测试成员","status":"0","phonenumber":"19900000301"%s}]}
               """
                .formatted(extra);
    }
}
