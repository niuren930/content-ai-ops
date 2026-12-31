package com.contentaiops.platform.infrastructure.preview;

import com.contentaiops.platform.application.port.out.file.PreviewRenderer;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.stereotype.Component;

/** 不依赖外部转换服务或公开文件地址，不产生持久化副本。 */
@Component
public class LocalPreviewRenderer implements PreviewRenderer {
    /** 缩略图最长边像素数。 */
    private static final int EDGE = 480;
    /** 解码前拒绝超大画布。 */
    private static final long MAX_PIXELS = 40_000_000L;
    /** 同时解码的文件数量受限，避免高并发占满堆。 */
    private final Semaphore slots = new Semaphore(3);

    /** 降采样后再等比缩放，透明区域使用白底，重新编码以移除原图元数据。 */
    @Override
    public byte[] thumbnail(InputStream input) throws IOException {
        if (!slots.tryAcquire()) throw new IOException("预览生成繁忙");
        try (var source = new MemoryCacheImageInputStream(input)) {
            var readers = ImageIO.getImageReaders(source);
            if (!readers.hasNext()) throw new IOException("无效的图片");
            var reader = readers.next();
            try {
                if (!Set.of("JPEG", "PNG").contains(reader.getFormatName().toUpperCase(java.util.Locale.ROOT)))
                    throw new IOException("不支持此图片");
                reader.setInput(source, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                int side = Math.max(width, height);
                if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS || side > 32000)
                    throw new IOException("图片尺寸超过预览上限");
                int sample = Math.max(1, side / EDGE);
                var params = reader.getDefaultReadParam();
                params.setSourceSubsampling(sample, sample, 0, 0);
                var frame = reader.read(0, params);
                double ratio = Math.min(1, (double) EDGE / side);
                int w = Math.max(1, (int) Math.round(width * ratio)), h = Math.max(1, (int) Math.round(height * ratio));
                var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try {
                    graphics.setRenderingHint(
                            RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    graphics.drawImage(frame, 0, 0, w, h, Color.WHITE, null);
                } finally {
                    graphics.dispose();
                }
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(image, "jpeg", output)) throw new IOException("缺少图片编码器");
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (RuntimeException e) {
            throw new IOException("无法解析图片", e);
        } finally {
            slots.release();
        }
    }

    /** 只提取纯文本，不执行宏、公式或外部引用。 */
    @Override
    public byte[] excerpt(InputStream input, String mime) throws IOException {
        if (!slots.tryAcquire()) throw new IOException("预览生成繁忙");
        try {
            return OfficeText.read(input, mime);
        } finally {
            slots.release();
        }
    }
}
