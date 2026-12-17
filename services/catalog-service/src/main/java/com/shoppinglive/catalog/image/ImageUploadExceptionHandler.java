package com.shoppinglive.catalog.image;

import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.web.CorrelationId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/** multipart 해석은 컨트롤러가 정해지기 전에 실패하므로 서비스 전역에서 먼저 잡아 사용자 실수를 400으로 알린다. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ImageUploadExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ImageUploadExceptionHandler.class);

    /** multipart 한도는 이미지 한도보다 조금 커서 여기 걸린 요청은 용량 초과다. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        return toResponse(ErrorCode.INVALID_REQUEST, ImageValidator.OVERSIZE_MESSAGE);
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingPart(
            MissingServletRequestPartException e) {
        return toResponse(
                ErrorCode.INVALID_REQUEST, "multipart 파트가 없습니다: " + e.getRequestPartName());
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMultipart(MultipartException e) {
        return toResponse(
                ErrorCode.INVALID_REQUEST, "파일 업로드 요청을 해석할 수 없습니다 (multipart/form-data 로 보내 주세요)");
    }

    /** 응답에는 경로 같은 내부 정보 없이 재시도 안내만 준다. */
    @ExceptionHandler(ImageStorageException.class)
    public ResponseEntity<ApiResponse<Void>> handleStorage(ImageStorageException e) {
        log.error("이미지 저장 실패: {}", e.detail(), e);
        return toResponse(e.errorCode(), e.getMessage());
    }

    private static ResponseEntity<ApiResponse<Void>> toResponse(ErrorCode code, String message) {
        return ResponseEntity.status(code.status())
                .body(ApiResponse.fail(code, message, CorrelationId.current()));
    }
}
