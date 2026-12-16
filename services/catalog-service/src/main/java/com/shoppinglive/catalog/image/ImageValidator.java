package com.shoppinglive.catalog.image;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;

/** 확장자와 Content-Type은 클라이언트가 바꿀 수 있으므로 파일 앞부분으로 형식을 판별하고 실제로 디코딩해 확인한다. */
final class ImageValidator {
    static final String OVERSIZE_MESSAGE = "이미지 용량이 5MB 를 초과합니다";
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final int MAX_EDGE_PIXELS = 8000;
    private static final String UNSUPPORTED_TYPE = "허용되지 않는 이미지 형식입니다 (JPEG, PNG 만 가능)";
    private static final String CORRUPTED = "손상되었거나 이미지로 해석할 수 없는 파일입니다";

    /** 전체 디코딩 때 메모리에 올릴 한 변의 최대 픽셀. 더 크면 건너뛰며 읽는다. */
    private static final int DECODE_TARGET_EDGE = 1024;

    private ImageValidator() {}

    static ImageFormat validate(byte[] content, String declaredContentType, String filename) {
        if (content.length == 0) throw invalid("빈 파일입니다");
        if (content.length > MAX_BYTES) throw invalid(OVERSIZE_MESSAGE);
        ImageFormat format =
                ImageFormat.detect(content).orElseThrow(() -> invalid(UNSUPPORTED_TYPE));
        if (!contentTypeMatches(format, declaredContentType)) {
            throw invalid("파일 형식(Content-Type)이 실제 이미지 형식과 일치하지 않습니다");
        }
        String extension = StringUtils.getFilenameExtension(filename);
        if (StringUtils.hasText(extension)
                && !format.acceptsExtension(extension.toLowerCase(Locale.ROOT))) {
            throw invalid("파일 확장자가 실제 이미지 형식과 일치하지 않습니다");
        }
        decode(format, content);
        return format;
    }

    /** 값이 없거나 형식을 모르는 클라이언트(curl 등)가 보내는 application/octet-stream 은 "미지정"으로 본다. */
    private static boolean contentTypeMatches(ImageFormat format, String declaredContentType) {
        if (!StringUtils.hasText(declaredContentType)) return true;
        try {
            MediaType mediaType = MediaType.parseMediaType(declaredContentType);
            return MediaType.APPLICATION_OCTET_STREAM.equalsTypeAndSubtype(mediaType)
                    || format.acceptsContentType(
                            (mediaType.getType() + "/" + mediaType.getSubtype())
                                    .toLowerCase(Locale.ROOT));
        } catch (InvalidMediaTypeException e) {
            return false;
        }
    }

    /**
     * 가로·세로를 먼저 읽어 한도를 넘으면 픽셀을 풀기 전에 거절하고(압축 폭탄 방어), 통과하면 끝까지 디코딩해 잘리거나 깨진 파일을 걸러 낸다. 큰 이미지는 건너뛴
     * 픽셀만 메모리에 올린다.
     */
    private static void decode(ImageFormat format, byte[] content) {
        ImageReader reader = ImageIO.getImageReadersByFormatName(format.extension()).next();
        try (ImageInputStream input =
                new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            reader.setInput(input, true, true);
            int longestEdge = Math.max(reader.getWidth(0), reader.getHeight(0));
            if (longestEdge > MAX_EDGE_PIXELS) {
                throw invalid("이미지 크기가 최대 8000x8000 픽셀을 초과합니다");
            }
            // JPEG reader 는 잘린 파일을 예외 없이 회색으로 채워 읽고 경고만 남긴다. 경고도 손상으로 본다.
            List<String> warnings = new ArrayList<>();
            reader.addIIOReadWarningListener((source, warning) -> warnings.add(warning));
            ImageReadParam param = reader.getDefaultReadParam();
            int step = Math.max(1, (longestEdge + DECODE_TARGET_EDGE - 1) / DECODE_TARGET_EDGE);
            param.setSourceSubsampling(step, step, 0, 0);
            reader.read(0, param);
            if (!warnings.isEmpty()) throw invalid(CORRUPTED);
        } catch (BusinessException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // 디코더는 손상 파일에 IIOException 외에도 IndexOutOfBounds 등 런타임 예외를 던진다.
            throw new BusinessException(ErrorCode.INVALID_REQUEST, CORRUPTED, e);
        } finally {
            reader.dispose();
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }
}
