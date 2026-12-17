package top.bogey.touch_tool.utils;

import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class HttpUtil {
    // OkHttp 客户端单例，每次请求基于它派生客户端，共享连接池与调度器
    private static final OkHttpClient client = new OkHttpClient();
    // 空请求体：OkHttp 的 POST/PUT/PATCH 必须携带请求体对象
    private static final RequestBody EMPTY_BODY = RequestBody.create(new byte[0], null);
    private static final MediaType OCTET_STREAM = MediaType.parse("application/octet-stream");

    // HTTP 请求结果
    public static class HttpResponse {
        public final int code;
        public final Map<String, String> headers;
        public final String body;
        // 异常信息，成功时为 null
        public final String error;
        // 大响应自动落盘时的文件路径，未落盘时为 null（此时 body 为摘要文案）
        public final String savedFilePath;

        public HttpResponse(int code, Map<String, String> headers, String body, String error) {
            this(code, headers, body, error, null);
        }

        public HttpResponse(int code, Map<String, String> headers, String body, String error, String savedFilePath) {
            this.code = code;
            this.headers = headers;
            this.body = body;
            this.error = error;
            this.savedFilePath = savedFilePath;
        }
    }

    // 上传文件片段：文件名与 MIME 留空时按文件自身推断
    public static class FilePart {
        public final File file;
        public final String fileName;
        public final String mediaType;

        public FilePart(File file) {
            this(file, null, null);
        }

        public FilePart(File file, String fileName, String mediaType) {
            this.file = file;
            this.fileName = fileName;
            this.mediaType = mediaType;
        }
    }

    // 发起一次同步 HTTP 请求，调用方需保证在后台线程执行
    public static HttpResponse request(String method, String url, String body, Map<String, String> headers, int timeoutSeconds, boolean ignoreSsl, boolean followRedirect) {
        return request(method, url, body, headers, timeoutSeconds, ignoreSsl, followRedirect, null);
    }

    // 带文件上传的请求：files 非空时改为 multipart/form-data 上传，body 作为普通文本字段忽略
    public static HttpResponse request(String method, String url, String body, Map<String, String> headers, int timeoutSeconds, boolean ignoreSsl, boolean followRedirect, Map<String, FilePart> files) {
        OkHttpClient httpClient = buildClient(timeoutSeconds, ignoreSsl, followRedirect);
        try {
            RequestBody requestBody;
            if (files != null && !files.isEmpty()) {
                requestBody = buildMultipart(files);
            } else {
                requestBody = buildTextBody(body, headers);
            }

            Request.Builder requestBuilder = new Request.Builder().url(url);
            switch (method) {
                case "GET" -> requestBuilder.get();
                case "HEAD" -> requestBuilder.head();
                // POST/PUT/PATCH 必须带请求体对象，body 为空时给空体
                case "POST" -> requestBuilder.post(requestBody == null ? EMPTY_BODY : requestBody);
                case "PUT" -> requestBuilder.put(requestBody == null ? EMPTY_BODY : requestBody);
                case "PATCH" -> requestBuilder.patch(requestBody == null ? EMPTY_BODY : requestBody);
                case "DELETE" -> requestBuilder.delete(requestBody);
                default -> requestBuilder.method(method, requestBody == null ? EMPTY_BODY : requestBody);
            }

            // 请求头逐项添加
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    requestBuilder.header(entry.getKey(), entry.getValue());
                }
            }

            // 同步执行请求，关闭响应时自动关闭响应体
            try (Response response = httpClient.newCall(requestBuilder.build()).execute()) {
                Map<String, String> responseHeaders = readHeaders(response.headers());
                ResponseBody responseBody = response.body();
                String responseBodyText = responseBody == null ? "" : responseBody.string();
                return new HttpResponse(response.code(), responseHeaders, responseBodyText, null);
            }
        } catch (Exception e) {
            // 请求失败：状态码置 0，记录异常信息
            return new HttpResponse(0, new HashMap<>(), "", e.getMessage());
        }
    }

    // 把响应体流式落盘，避免大文件先读进内存
    public static HttpResponse downloadToFile(String method, String url, String body, Map<String, String> headers, int timeoutSeconds, boolean ignoreSsl, boolean followRedirect, File targetFile) {
        if (targetFile == null) return new HttpResponse(0, new HashMap<>(), "", "保存路径为空");

        OkHttpClient httpClient = buildClient(timeoutSeconds, ignoreSsl, followRedirect);
        Request.Builder requestBuilder = new Request.Builder().url(url);
        RequestBody requestBody = buildTextBody(body, headers);
        switch (method) {
            case "GET" -> requestBuilder.get();
            case "HEAD" -> requestBuilder.head();
            case "POST" -> requestBuilder.post(requestBody == null ? EMPTY_BODY : requestBody);
            case "PUT" -> requestBuilder.put(requestBody == null ? EMPTY_BODY : requestBody);
            case "PATCH" -> requestBuilder.patch(requestBody == null ? EMPTY_BODY : requestBody);
            case "DELETE" -> requestBuilder.delete(requestBody);
            default -> requestBuilder.method(method, requestBody == null ? EMPTY_BODY : requestBody);
        }
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                requestBuilder.header(entry.getKey(), entry.getValue());
            }
        }

        try (Response response = httpClient.newCall(requestBuilder.build()).execute()) {
            Map<String, String> responseHeaders = readHeaders(response.headers());
            ResponseBody responseBody = response.body();
            if (responseBody == null) {
                return new HttpResponse(response.code(), responseHeaders, "", "响应体为空");
            }

            File parent = targetFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();

            long total = 0;
            try (InputStream input = responseBody.byteStream(); OutputStream output = new FileOutputStream(targetFile)) {
                byte[] buffer = new byte[8192];
                int length;
                while ((length = input.read(buffer)) != -1) {
                    output.write(buffer, 0, length);
                    total += length;
                }
            }
            return new HttpResponse(response.code(), responseHeaders, "已保存 " + total + " 字节到 " + targetFile.getAbsolutePath(), null);
        } catch (Exception e) {
            return new HttpResponse(0, new HashMap<>(), "", e.getMessage());
        }
    }

    // 大响应自动落盘（G1）：响应超过阈值时流式写 autoSaveFile，返回摘要与落盘路径；
    // 先看 Content-Length，声明了且超阈值直接走文件；未声明则边读边计数，超阈值切换续写
    public static HttpResponse requestWithAutoSave(String method, String url, String body, Map<String, String> headers, int timeoutSeconds, boolean ignoreSsl, boolean followRedirect, Map<String, FilePart> files, long autoSaveThreshold, File autoSaveFile) {
        if (autoSaveFile == null) {
            return request(method, url, body, headers, timeoutSeconds, ignoreSsl, followRedirect, files);
        }

        OkHttpClient httpClient = buildClient(timeoutSeconds, ignoreSsl, followRedirect);
        try {
            RequestBody requestBody;
            if (files != null && !files.isEmpty()) {
                requestBody = buildMultipart(files);
            } else {
                requestBody = buildTextBody(body, headers);
            }

            Request.Builder requestBuilder = new Request.Builder().url(url);
            switch (method) {
                case "GET" -> requestBuilder.get();
                case "HEAD" -> requestBuilder.head();
                case "POST" -> requestBuilder.post(requestBody == null ? EMPTY_BODY : requestBody);
                case "PUT" -> requestBuilder.put(requestBody == null ? EMPTY_BODY : requestBody);
                case "PATCH" -> requestBuilder.patch(requestBody == null ? EMPTY_BODY : requestBody);
                case "DELETE" -> requestBuilder.delete(requestBody);
                default -> requestBuilder.method(method, requestBody == null ? EMPTY_BODY : requestBody);
            }
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    requestBuilder.header(entry.getKey(), entry.getValue());
                }
            }

            try (Response response = httpClient.newCall(requestBuilder.build()).execute()) {
                Map<String, String> responseHeaders = readHeaders(response.headers());
                ResponseBody responseBody = response.body();
                if (responseBody == null) {
                    return new HttpResponse(response.code(), responseHeaders, "", "响应体为空");
                }

                long contentLength = responseBody.contentLength();
                if (contentLength >= 0 && contentLength > autoSaveThreshold) {
                    // 长度已声明且超阈值：直接流式写文件，不经过内存
                    return streamToFile(response.code(), responseHeaders, responseBody, autoSaveFile);
                }

                // 未声明长度或声明未超阈值：边读边计数，超阈值时把已读部分与剩余全部续写到文件
                File parent = autoSaveFile.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();

                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                try (InputStream input = responseBody.byteStream()) {
                    byte[] chunk = new byte[8192];
                    int length;
                    long total = 0;
                    while ((length = input.read(chunk)) != -1) {
                        total += length;
                        if (autoSaveThreshold > 0 && total > autoSaveThreshold) {
                            try (OutputStream output = new FileOutputStream(autoSaveFile)) {
                                buffer.writeTo(output);
                                output.write(chunk, 0, length);
                                while ((length = input.read(chunk)) != -1) {
                                    output.write(chunk, 0, length);
                                    total += length;
                                }
                            }
                            return savedResponse(response.code(), responseHeaders, autoSaveFile, total);
                        }
                        buffer.write(chunk, 0, length);
                    }
                }
                return new HttpResponse(response.code(), responseHeaders, buffer.toString(StandardCharsets.UTF_8), null);
            }
        } catch (Exception e) {
            return new HttpResponse(0, new HashMap<>(), "", e.getMessage());
        }
    }

    // 声明长度已知超阈值时的纯流式落盘
    private static HttpResponse streamToFile(int code, Map<String, String> headers, ResponseBody responseBody, File targetFile) {
        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();

        long total = 0;
        try (InputStream input = responseBody.byteStream(); OutputStream output = new FileOutputStream(targetFile)) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = input.read(buffer)) != -1) {
                output.write(buffer, 0, length);
                total += length;
            }
        } catch (Exception e) {
            return new HttpResponse(0, new HashMap<>(), "", e.getMessage());
        }
        return savedResponse(code, headers, targetFile, total);
    }

    // 落盘结果：body 写摘要文案，savedFilePath 带路径供调用方写输出针脚
    private static HttpResponse savedResponse(int code, Map<String, String> headers, File targetFile, long total) {
        String summary = "已保存到 " + targetFile.getAbsolutePath() + "（" + total + " 字节）";
        return new HttpResponse(code, headers, summary, null, targetFile.getAbsolutePath());
    }

    // 连接/读取/整体超时与 SSL 处理集中在这里
    private static OkHttpClient buildClient(int timeoutSeconds, boolean ignoreSsl, boolean followRedirect) {
        // 连接与读取超时，<=0 时按 30 秒处理
        int timeout = timeoutSeconds <= 0 ? 30 : timeoutSeconds;
        OkHttpClient.Builder builder = client.newBuilder()
                .connectTimeout(timeout, TimeUnit.SECONDS)
                .readTimeout(timeout, TimeUnit.SECONDS)
                // 整体超时按原始值设置，<=0 表示不限制整体超时
                .callTimeout(Math.max(timeoutSeconds, 0), TimeUnit.SECONDS)
                .followRedirects(followRedirect)
                .followSslRedirects(followRedirect);

        // 忽略 SSL 校验时信任所有证书与主机名
        if (ignoreSsl) {
            X509TrustManager trustManager = new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            };
            try {
                SSLContext sslContext = SSLContext.getInstance("TLS");
                sslContext.init(null, new TrustManager[]{trustManager}, new SecureRandom());
                builder.sslSocketFactory(sslContext.getSocketFactory(), trustManager);
            } catch (GeneralSecurityException ignored) {
                // TLS 协议必然存在，忽略
            }
            builder.hostnameVerifier((hostname, session) -> true);
        }
        return builder.build();
    }

    // 普通文本请求体：Content-Type 优先取请求头里的值
    private static RequestBody buildTextBody(String body, Map<String, String> headers) {
        if (body == null || body.isEmpty()) return null;
        String contentType = headers != null ? headers.get("Content-Type") : null;
        if (contentType == null || contentType.isEmpty()) contentType = "application/json; charset=utf-8";
        return RequestBody.create(body, MediaType.parse(contentType));
    }

    // 文件上传表单：字段名 → 文件
    private static RequestBody buildMultipart(Map<String, FilePart> files) {
        MultipartBody.Builder builder = new MultipartBody.Builder().setType(MultipartBody.FORM);
        for (Map.Entry<String, FilePart> entry : files.entrySet()) {
            FilePart part = entry.getValue();
            if (part == null || part.file == null) continue;
            String fileName = part.fileName == null || part.fileName.isEmpty() ? part.file.getName() : part.fileName;
            MediaType mediaType = part.mediaType == null || part.mediaType.isEmpty() ? guessMediaType(fileName) : MediaType.parse(part.mediaType);
            if (mediaType == null) mediaType = OCTET_STREAM;
            builder.addFormDataPart(entry.getKey(), fileName, RequestBody.create(part.file, mediaType));
        }
        return builder.build();
    }

    // 按扩展名推断 MIME，推断不出按二进制流处理
    private static MediaType guessMediaType(String fileName) {
        int index = fileName.lastIndexOf('.');
        if (index < 0 || index == fileName.length() - 1) return OCTET_STREAM;
        String extension = fileName.substring(index + 1).toLowerCase();
        String mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        if (mimeType == null) return OCTET_STREAM;
        return MediaType.parse(mimeType);
    }

    // 响应头遍历，同名头取第一个值
    private static Map<String, String> readHeaders(Headers responseHeaderList) {
        Map<String, String> responseHeaders = new LinkedHashMap<>();
        for (int i = 0; i < responseHeaderList.size(); i++) {
            String name = responseHeaderList.name(i);
            if (!responseHeaders.containsKey(name)) {
                responseHeaders.put(name, responseHeaderList.value(i));
            }
        }
        return responseHeaders;
    }
}
