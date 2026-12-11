package com.zllcy.liverecord.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

@Component
public class HttpSupport {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public HttpSupport(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    public JsonNode getJson(String url, Map<String, String> headers) {
        HttpResponse<String> response = getString(url, headers);
        if (response.statusCode() >= 400) {
            throw new PlatformException("接口请求失败 (HTTP " + response.statusCode() + ")");
        }
        return parseJson(response.body());
    }

    public JsonNode parseJson(String body) {
        try {
            return objectMapper.readTree(body);
        } catch (IOException e) {
            throw new PlatformException("接口返回了无法解析的数据");
        }
    }

    public HttpResponse<String> getString(String url, Map<String, String> headers) {
        return send(buildRequest(url, headers));
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PlatformException("请求被中断");
        } catch (IOException e) {
            throw new PlatformException("网络请求失败: " + e.getMessage());
        }
    }

    /**
     * 提交 {@code application/x-www-form-urlencoded} 表单并解析 JSON 响应。
     */
    public JsonNode postForm(String url, Map<String, String> form, Map<String, String> headers) {
        StringBuilder body = new StringBuilder();
        if (form != null) {
            form.forEach((name, value) -> {
                if (name == null || value == null) {
                    return;
                }
                if (!body.isEmpty()) {
                    body.append('&');
                }
                body.append(URLEncoder.encode(name, StandardCharsets.UTF_8))
                        .append('=')
                        .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
            });
        }
        HttpRequest.Builder builder = newRequest(url, headers);
        builder.header("Content-Type", "application/x-www-form-urlencoded");
        builder.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        HttpResponse<String> response = send(builder.build());
        if (response.statusCode() >= 400) {
            throw new PlatformException("接口请求失败 (HTTP " + response.statusCode() + ")");
        }
        try {
            return objectMapper.readTree(response.body());
        } catch (IOException e) {
            throw new PlatformException("接口返回了无法解析的数据");
        }
    }

    /**
     * 请求短链接并返回跟随跳转后的最终地址。
     */
    public URI resolveRedirect(String url, Map<String, String> headers) {
        HttpRequest request = buildRequest(url, headers);
        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            return response.uri();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PlatformException("短链接解析被中断");
        } catch (IOException e) {
            throw new PlatformException("短链接解析失败: " + e.getMessage());
        }
    }

    private HttpRequest buildRequest(String url, Map<String, String> headers) {
        return newRequest(url, headers).GET().build();
    }

    private HttpRequest.Builder newRequest(String url, Map<String, String> headers) {
        HttpRequest.Builder builder;
        try {
            builder = HttpRequest.newBuilder(URI.create(url));
        } catch (IllegalArgumentException e) {
            throw new PlatformException("无效的请求地址: " + url);
        }
        builder.timeout(REQUEST_TIMEOUT);
        if (headers != null) {
            headers.forEach((name, value) -> {
                if (name != null && value != null && !value.isBlank()) {
                    builder.header(name, value);
                }
            });
        }
        return builder;
    }
}
