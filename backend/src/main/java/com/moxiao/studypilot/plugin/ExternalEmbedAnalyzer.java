package com.moxiao.studypilot.plugin;

import jakarta.annotation.PreDestroy;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.ManagedHttpClientConnectionFactory;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import static com.moxiao.studypilot.plugin.PluginDtos.EmbedAnalysis;
import static com.moxiao.studypilot.plugin.PluginDtos.EmbedRequest;

@Service
class ExternalEmbedAnalyzer {
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final int TIMEOUT_SECONDS = 4;
    private static final Pattern TITLE = Pattern.compile("(?is)<title\\b[^<>]{0,256}>([^<]{0,4096})</title\\s*>");
    private static final Timeout HTTP_TIMEOUT = Timeout.ofSeconds(TIMEOUT_SECONDS);

    private final ObjectMapper mapper;
    private final ThreadPoolExecutor probes = new ThreadPoolExecutor(0, 8, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "plugin-embed-probe");
                thread.setDaemon(true);
                return thread;
            });

    ExternalEmbedAnalyzer(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    EmbedAnalysis analyze(EmbedRequest input) {
        URI target = httpsUri(input.url());
        Probe result = probe(target);
        String host = target.getHost();
        String name = input.preferredName() == null || input.preferredName().isBlank()
                ? (result.title() == null ? host : result.title()) : input.preferredName().strip();
        return new EmbedAnalysis(input.url(), host, result.title(), result.warning() == null, result.warning(),
                manifest(input.url(), host, name));
    }

    @PreDestroy
    void shutdown() {
        probes.shutdownNow();
    }

    private Probe probe(URI target) {
        HttpGet request = new HttpGet(target);
        try {
            var work = probes.submit(() -> fetch(target, request));
            try {
                return work.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException timeout) {
                request.cancel();
                work.cancel(true);
                return new Probe(null, "嵌入探测超时");
            } catch (InterruptedException interrupted) {
                request.cancel();
                work.cancel(true);
                Thread.currentThread().interrupt();
                return new Probe(null, "嵌入探测已中断");
            } catch (ExecutionException failed) {
                if (failed.getCause() instanceof IllegalArgumentException rejected) {
                    throw rejected;
                }
                return new Probe(null, "无法确认目标站点的嵌入策略");
            }
        } catch (RejectedExecutionException busy) {
            return new Probe(null, "嵌入探测繁忙");
        }
    }

    private static Probe fetch(URI target, HttpGet request) throws IOException {
        InetAddress address = checkedAddress(InetAddress.getAllByName(target.getHost()));
        if (request.isCancelled()) {
            return new Probe(null, "嵌入探测已取消");
        }
        // Keep the original TLS hostname and pin the socket to an already validated address.
        HttpHost destination = new HttpHost("https", address, target.getHost(), target.getPort());
        var manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setConnectionFactory(ManagedHttpClientConnectionFactory.builder().http1Config(Http1Config.custom()
                        .setMaxHeaderCount(64).setMaxLineLength(8192).build()).build())
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(HTTP_TIMEOUT).build())
                .build();
        var client = HttpClients.custom().setConnectionManager(manager)
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(HTTP_TIMEOUT).build())
                .disableRedirectHandling().disableAutomaticRetries().disableContentCompression()
                .disableCookieManagement().disableAuthCaching().build();
        try {
            ClassicHttpResponse response = client.executeOpen(destination, request, null);
            int status = response.getCode();
            if (status < 200 || status >= 300) {
                return new Probe(null, status >= 300 && status < 400
                        ? "站点返回重定向，请探测最终 HTTPS 地址" : "站点返回 HTTP " + status);
            }
            var entity = response.getEntity();
            String title = null;
            if (entity != null && entity.getContentType() != null
                    && entity.getContentType().toLowerCase(Locale.ROOT).startsWith("text/html")) {
                byte[] content = entity.getContent().readNBytes(MAX_BODY_BYTES);
                title = title(new String(content, StandardCharsets.UTF_8));
            }
            return new Probe(title, frameWarning(headerValues(response, "Content-Security-Policy"),
                    headerValues(response, "X-Frame-Options")));
        } finally {
            // Closing gracefully can drain the rest of the response after the byte limit.
            client.close(CloseMode.IMMEDIATE);
        }
    }

    private static URI httpsUri(String url) {
        if (url == null || url.length() > 1000 || !url.startsWith("https://")) {
            throw new IllegalArgumentException("嵌入地址必须使用 HTTPS");
        }
        URI uri = URI.create(url);
        String host = uri.getHost();
        if (host == null || host.indexOf('%') >= 0 || uri.getRawUserInfo() != null
                || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new IllegalArgumentException("嵌入地址无效");
        }
        String hostname = host.toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
        if (hostname.equals("localhost") || hostname.endsWith(".localhost")
                || hostname.equals("metadata.google.internal")) {
            throw new IllegalArgumentException("嵌入地址必须指向公网");
        }
        return uri;
    }

    static InetAddress checkedAddress(InetAddress[] addresses) {
        if (addresses.length == 0 || Arrays.stream(addresses).anyMatch(address -> !isPublic(address))) {
            throw new IllegalArgumentException("嵌入地址必须指向公网");
        }
        return addresses[0];
    }

    private static boolean isPublic(InetAddress address) {
        byte[] ip = address.getAddress();
        int a = ip[0] & 255;
        int b = ip[1] & 255;
        int c = ip[2] & 255;
        if (address instanceof Inet6Address) {
            // Current global-unicast space, excluding special-purpose and transition prefixes.
            return (a & 0xe0) == 0x20 && !(a == 0x20 && (b == 2
                    || b == 1 && (c < 2 || c == 0x0d && (ip[3] & 255) == 0xb8)))
                    && !(a == 0x3f && b == 0xff);
        }
        return a > 0 && a < 224 && a != 10 && a != 127
                && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 169 && b == 254) && !(a == 172 && b >= 16 && b <= 31)
                && !(a == 192 && (b == 168 || b == 0 && (c == 0 || c == 2)
                        || b == 88 && c == 99))
                && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                && !(a == 203 && b == 0 && c == 113)
                && !Arrays.equals(ip, new byte[]{(byte) 168, 63, (byte) 129, 16});
    }

    private static List<String> headerValues(ClassicHttpResponse response, String name) {
        return Arrays.stream(response.getHeaders(name)).map(Header::getValue).toList();
    }

    static String frameWarning(List<String> csp, List<String> frameOptions) {
        boolean hasAncestors = false;
        for (String header : csp) {
            for (String policy : header.split(",")) {
                for (String directive : policy.split(";")) {
                    String[] tokens = directive.strip().split("\\s+");
                    if (tokens[0].equalsIgnoreCase("frame-ancestors")) {
                        hasAncestors = true;
                        if (Arrays.stream(tokens).skip(1).noneMatch("*"::equals)) {
                            return "站点通过 CSP frame-ancestors 限制嵌入";
                        }
                        break;
                    }
                }
            }
        }
        if (!hasAncestors && frameOptions.stream().anyMatch(value -> !value.isBlank())) {
            return "站点通过 X-Frame-Options 限制嵌入";
        }
        return null;
    }

    static String title(String html) {
        var match = TITLE.matcher(html);
        if (!match.find()) {
            return null;
        }
        String title = HtmlUtils.htmlUnescape(match.group(1)).replaceAll("\\s+", " ").strip();
        return title.isEmpty() ? null : shorten(title, 120);
    }

    private ObjectNode manifest(String url, String host, String name) {
        String slug = host.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceFirst("^-", "");
        slug = shorten(slug, 48).replaceFirst("-$", "");
        var manifest = mapper.createObjectNode().put("schemaVersion", "1.0")
                .put("slug", slug.length() < 2 ? "external-site" : slug)
                .put("name", shorten(name, 120)).put("version", "1.0.0")
                .put("description", "嵌入 " + host).put("pluginType", "EXTERNAL_EMBED");
        manifest.putObject("frontend").put("mode", "EXTERNAL_EMBED").put("externalUrl", url);
        manifest.putObject("permissions").put("storage", "none").put("network", "embed-only");
        return manifest;
    }

    private static String shorten(String text, int limit) {
        return text.substring(0, text.offsetByCodePoints(0, Math.min(limit, text.codePointCount(0, text.length()))));
    }

    private record Probe(String title, String warning) {}
}
