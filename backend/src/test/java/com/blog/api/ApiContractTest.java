package com.blog.api;

import com.blog.api.response.ApiResponse;
import com.blog.api.response.PageResult;
import com.blog.common.ErrorCode;
import com.blog.entity.User;
import com.blog.vo.SessionVo;
import com.blog.vo.UserVo;
import com.blog.vo.VoMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 统一响应信封、脱敏 VO 与匿名会话显式 null 契约单元测试（基于 Jackson）。
 */
public class ApiContractTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    public void successResponseShouldFollowStableEnvelope() throws Exception {
        ApiResponse<String> response = ApiResponse.success("ok", "完成");

        String json = objectMapper.writeValueAsString(response);

        assertTrue(json.contains("\"success\":true"));
        assertTrue(json.contains("\"data\":\"ok\""));
        assertTrue(json.contains("\"message\":\"完成\""));
    }

    @Test
    public void errorResponseShouldExposeCodeAndFieldErrors() throws Exception {
        ApiResponse<Void> response = ApiResponse.error(
                ErrorCode.VALIDATION_ERROR,
                "参数校验失败",
                Collections.singletonMap("title", "标题不能为空")
        );

        String json = objectMapper.writeValueAsString(response);

        assertTrue(json.contains("\"success\":false"));
        assertTrue(json.contains("\"code\":\"VALIDATION_ERROR\""));
        assertTrue(json.contains("\"title\":\"标题不能为空\""));
    }

    @Test
    public void userVoShouldNeverContainPasswordHashOrAuthVersion() throws Exception {
        User user = new User();
        user.setId(7);
        user.setUsername("writer");
        user.setPassword("$2a$10$sensitive-hash");
        user.setAuthVersion(9L);
        user.setNickname("写作者");
        user.setRole(0);

        UserVo vo = VoMapper.toUserVo(user);
        String json = objectMapper.writeValueAsString(vo);

        assertEquals(Integer.valueOf(7), vo.getId());
        assertFalse(json.toLowerCase().contains("password"));
        assertFalse(json.contains("sensitive-hash"));
        assertFalse(json.contains("authVersion"));
    }

    @Test
    public void userVoShouldExposeProfileBiography() {
        User user = new User();
        user.setId(7);
        user.setUsername("writer");
        user.setBio("写代码，也认真记录生活。");

        UserVo vo = VoMapper.toUserVo(user);

        assertEquals("写代码，也认真记录生活。", vo.getBio());
    }

    @Test
    public void pageResultShouldCalculateTotalPages() {
        PageResult<String> page = new PageResult<>(Collections.singletonList("first"), 2, 10, 21);

        assertEquals(3, page.getTotalPages());
        assertEquals(2, page.getPage());
    }

    @Test
    public void anonymousSessionShouldKeepExplicitNullUserField() throws Exception {
        ApiResponse<SessionVo> response = ApiResponse.success(new SessionVo(false, null));

        String json = objectMapper.writeValueAsString(response);

        assertTrue(json, json.contains("\"authenticated\":false"));
        assertTrue(json, json.contains("\"user\":null"));
    }
}
