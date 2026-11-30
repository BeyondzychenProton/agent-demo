package com.beyondzy.demo.contract.directory;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;

/** 满天星推送批次。反序列化时校验整批，删除记录仅校验来源主键和版本。 */
public record DirectoryPush(List<Department> departments, List<Member> users) {
    public DirectoryPush {
        departments = departments == null ? List.of() : departments;
        users = users == null ? List.of() : users;
        int size = departments.size() + users.size();
        require(size > 0 && size <= 500, "Expected 1 to 500 records");
        for (Department row : departments) {
            require(row != null, "Null department");
            validateRow(row.deptId(), row.version(), row.delFlag());
            if (!row.deleted()) {
                require(
                        (row.parentId() == null || row.parentId() >= 0)
                                && !row.deptId().equals(row.parentId()),
                        "Invalid parentId");
                require(
                        validText(row.deptName(), 30) && validStatus(row.status()),
                        "Invalid department");
            }
        }
        for (Member row : users) {
            require(row != null, "Null user");
            validateRow(row.userId(), row.version(), row.delFlag());
            if (!row.deleted()) {
                require(row.deptId() == null || row.deptId() >= 0, "Invalid deptId");
                require(
                        validText(row.userName(), 50)
                                && validText(row.nickName(), 50)
                                && (row.email() == null || length(row.email()) <= 50)
                                && validStatus(row.status()),
                        "Invalid user");
                require(
                        row.phonenumber() != null
                                && row.phonenumber().strip().matches("^\\+?[0-9]{7,20}$"),
                        "Invalid phonenumber");
                require(
                        (row.employeeNo() == null || length(row.employeeNo()) <= 64)
                                && (row.employmentStatus() == null
                                        || length(row.employmentStatus()) <= 32),
                        "Invalid employee profile");
                require(
                        row.groups().size() <= 50
                                && row.groups().stream().allMatch(group -> validText(group, 100))
                                && row.groups().stream().distinct().count() == row.groups().size(),
                        "Invalid groups");
                var postIds = new HashSet<Long>();
                for (Post post : row.posts()) {
                    require(
                            post != null && post.postId() != null && post.postId() > 0,
                            "Invalid postId");
                    require(
                            validText(post.postCode(), 64) && validText(post.postName(), 50),
                            "Invalid post");
                    require(postIds.add(post.postId()), "Duplicate postId");
                }
            }
        }
    }

    /** 部门变更，保留来源字段名及状态值。 */
    public record Department(
            Long deptId,
            Long version,
            String delFlag,
            Long parentId,
            String deptName,
            Integer orderNum,
            String status) {
        public boolean deleted() {
            return "2".equals(delFlag);
        }
    }

    /** 用户变更。手机号只接收，序列化推送历史时不写出。 */
    public record Member(
            Long userId,
            Long version,
            String delFlag,
            Long deptId,
            String userName,
            String nickName,
            String email,
            String status,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String phonenumber,
            @Schema(description = "当前有效岗位列表") List<Post> posts,
            @Schema(description = "来源工号") String employeeNo,
            @Schema(description = "来源在职状态") String employmentStatus,
            @Schema(description = "来源组织分组") List<String> groups) {
        public Member {
            posts = posts == null ? List.of() : posts;
            groups = groups == null ? List.of() : groups;
        }

        public Member(
                Long userId,
                Long version,
                String delFlag,
                Long deptId,
                String userName,
                String nickName,
                String email,
                String status,
                String phonenumber,
                List<Post> posts) {
            this(
                    userId,
                    version,
                    delFlag,
                    deptId,
                    userName,
                    nickName,
                    email,
                    status,
                    phonenumber,
                    posts,
                    null,
                    null,
                    null);
        }

        public boolean deleted() {
            return "2".equals(delFlag);
        }
    }

    /** 用户当前有效岗位，由 sys_user_post 关联 sys_post 组装，支持一人多岗。 */
    @Schema(description = "满天星用户的有效岗位")
    public record Post(
            @Schema(description = "来源岗位 ID，正的有符号 64 位整数") Long postId,
            @Schema(description = "岗位编码") String postCode,
            @Schema(description = "岗位名称") String postName) {}

    private static void validateRow(Long id, Long version, String delFlag) {
        require(id != null && id > 0 && version != null && version > 0, "Invalid ID or version");
        require("0".equals(delFlag) || "2".equals(delFlag), "Invalid delFlag");
    }

    private static boolean validText(String text, int maxLength) {
        return text != null && !text.isBlank() && length(text) <= maxLength;
    }

    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    private static boolean validStatus(String status) {
        return "0".equals(status) || "1".equals(status);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
