package com.j.joker.operations;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 给尚未刷新的运营后台和代理页面返回同一条可读提示。异常先退出派卡事务，确保申请占位也回滚。 */
@RestControllerAdvice(assignableTypes = {CardDispatch.class, AgencyController.class})
class CardReceiptCompatibility {
    static final class RefreshRequired extends RuntimeException {
        RefreshRequired(String requestId) {
            super("此笔房卡需要使用新版页面查看复核结果，请刷新后按原请求号重试。本次操作未派卡。请求号 " + requestId);
        }
    }

    @ExceptionHandler(RefreshRequired.class)
    ProblemDetail refresh(RefreshRequired error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, error.getMessage());
    }
}
