package com.blog.common;

import com.blog.api.response.ApiResponse;
import com.blog.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全局错误码枚举、业务异常与统一响应信封单元测试。
 */
class ErrorCodeAndBusinessExceptionTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void errorCodesShouldHaveUniqueCodesValidHttpStatusesAndChineseDefaultMessages() {
        Set<String> seenCodes = new HashSet<>();
        for (ErrorCode errorCode : ErrorCode.values()) {
            assertNotNull(errorCode.getHttpStatus(), "HTTP 状态不能为空：" + errorCode);
            assertTrue(errorCode.getStatus() >= 400 && errorCode.getStatus() < 600);
            assertNotNull(errorCode.getCode());
            assertFalse(errorCode.getCode().isBlank());
            assertEquals(errorCode.name(), errorCode.getCode());
            assertTrue(seenCodes.add(errorCode.getCode()), "错误码不得重复：" + errorCode.getCode());
            assertNotNull(errorCode.getDefaultMessage());
            assertFalse(errorCode.getDefaultMessage().isBlank());
            assertEquals(errorCode, ErrorCode.fromCode(errorCode.getCode()));
        }

        assertNull(ErrorCode.fromCode(null));
        assertNull(ErrorCode.fromCode("   "));
        assertNull(ErrorCode.fromCode("NON_EXISTENT_CODE"));
    }

    @Test
    void businessExceptionShouldFallbackMessageAndProtectFieldErrorsImmutability() {
        BusinessException defaultMsgEx = new BusinessException(ErrorCode.AUTH_REQUIRED);
        assertEquals(HttpStatus.UNAUTHORIZED.value(), defaultMsgEx.getStatus());
        assertEquals("AUTH_REQUIRED", defaultMsgEx.getCode());
        assertEquals(ErrorCode.AUTH_REQUIRED.getDefaultMessage(), defaultMsgEx.getMessage());
        assertNull(defaultMsgEx.getFieldErrors());

        BusinessException blankMsgEx = new BusinessException(ErrorCode.NOT_FOUND, "   ");
        assertEquals(ErrorCode.NOT_FOUND.getDefaultMessage(), blankMsgEx.getMessage());

        Map<String, String> mutable = new HashMap<>();
        mutable.put("title", "标题不能为空");
        BusinessException validationEx = BusinessException.validation(mutable);
        mutable.put("title", "篡改值");

        assertEquals(400, validationEx.getStatus());
        assertEquals("VALIDATION_ERROR", validationEx.getCode());
        assertEquals("标题不能为空", validationEx.getFieldErrors().get("title"));
        assertThrows(UnsupportedOperationException.class,
                () -> validationEx.getFieldErrors().put("extra", "nope"));

        BusinessException singleFieldEx = BusinessException.validation("oldPassword", "原密码错误");
        assertEquals("原密码错误", singleFieldEx.getMessage());
        assertEquals("原密码错误", singleFieldEx.getFieldErrors().get("oldPassword"));
    }

    @Test
    void apiResponseWithErrorCodeShouldSerializeCleanJsonWithoutNullFields() throws Exception {
        ApiResponse<Void> errorResponse = ApiResponse.error(
                ErrorCode.ADMIN_REQUIRED,
                null
        );
        String errorJson = objectMapper.writeValueAsString(errorResponse);

        assertTrue(errorJson.contains("\"success\":false"));
        assertTrue(errorJson.contains("\"code\":\"ADMIN_REQUIRED\""));
        assertTrue(errorJson.contains("\"message\":\"当前账号没有管理员权限\""));
        assertFalse(errorJson.contains("\"data\":null"));
        assertFalse(errorJson.contains("\"fieldErrors\":null"));

        ApiResponse<String> successResponse = ApiResponse.success("ok");
        String successJson = objectMapper.writeValueAsString(successResponse);
        assertTrue(successJson.contains("\"success\":true"));
        assertTrue(successJson.contains("\"data\":\"ok\""));
        assertFalse(successJson.contains("\"error\":null"));
        assertFalse(successJson.contains("\"message\":null"));
    }
}
