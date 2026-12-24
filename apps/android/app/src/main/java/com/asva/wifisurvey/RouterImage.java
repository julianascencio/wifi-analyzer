package com.asva.wifisurvey;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Read one explicitly selected client list. No image, URI or OCR output is saved. */
final class RouterImage {
    static void read(ContentResolver resolver, Uri uri, Consumer<String> callback) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                Bitmap bitmap = load(resolver, uri);
                recognize(bitmap, callback);
            } catch (IOException | RuntimeException | LinkageError failed) {
                main.post(() -> callback.accept(""));
            }
        }, "router-list-reader").start();
    }

    private static Bitmap load(ContentResolver resolver, Uri uri) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) throw new IOException();
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = resolver.openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        int width = options.outWidth, height = options.outHeight;
        if (width <= 0 || height <= 0 || width > 16384 || height > 16384) throw new IOException();
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while ((long) width * height / options.inSampleSize / options.inSampleSize > 5_000_000L)
            options.inSampleSize *= 2;
        try (InputStream input = resolver.openInputStream(uri)) {
            Bitmap bitmap = BitmapFactory.decodeStream(input, null, options);
            if (bitmap == null) throw new IOException();
            return bitmap;
        }
    }

    private static void recognize(Bitmap bitmap, Consumer<String> callback) {
        TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener(result -> {
                String output = "";
                try {
                    if (result.isSuccessful()) output = layout(result.getResult());
                } catch (IllegalArgumentException tooLarge) {
                    // Ask for a smaller crop instead of showing a partial table.
                } finally {
                    recognizer.close();
                    bitmap.recycle();
                }
                callback.accept(output);
            });
        } catch (RuntimeException | LinkageError failed) {
            recognizer.close();
            bitmap.recycle();
            throw failed;
        }
    }

    private static String layout(Text result) {
        List<OcrTable.Line> lines = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Rect r = line.getBoundingBox();
                if (r == null) return result.getText();
                lines.add(new OcrTable.Line(line.getText(), r.left, r.top, r.right, r.bottom));
            }
        }
        return OcrTable.rows(lines);
    }
}
