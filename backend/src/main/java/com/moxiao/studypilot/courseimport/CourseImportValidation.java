package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.courseimport.CourseImportDtos.Source;
import jakarta.validation.Validator;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
class CourseImportValidation {
    private static final Pattern BVID = Pattern.compile("^BV[0-9A-Za-z]{10}$");
    private static final Set<String> BILIBILI_HOSTS = Set.of("api.bilibili.com", "www.bilibili.com");
    private final Validator validator;

    CourseImportValidation(Validator validator) {
        this.validator = validator;
    }

    void validatePreview(List<Source> sources, CourseImportOutline outline) {
        try {
            require(sources != null, "缺少课程来源列表");
            var sourceIds = new HashSet<String>();
            for (Source source : sources) {
                require(source != null && source.id() != null && !source.id().isBlank() && sourceIds.add(source.id()),
                        "课程来源 ID 无效或重复");
                require(source.title() != null && !source.title().isBlank() && source.url() != null
                        && source.url().length() <= 2048, "课程来源缺少标题或有效 URL");
                URI uri = webUrl(source.url());
                if ("BILIBILI".equals(source.sourceType())) {
                    require(validBvid(source.bvid()) && BILIBILI_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT)),
                            "B站来源无效");
                }
            }
            validateOutline(outline, sources);
        } catch (IllegalArgumentException exception) {
            throw CourseImportAiClient.invalidResponse();
        }
    }

    void validateOutline(CourseImportOutline outline, List<Source> sources) {
        require(outline != null && validator.validate(outline).isEmpty(), "课程大纲字段无效");
        Set<String> sourceIds = sources.stream().map(Source::id).collect(Collectors.toSet());
        var moduleCodes = new HashSet<String>();
        var nodeCodes = new HashSet<String>();
        unique(outline.stages(), s -> s.code().toUpperCase(Locale.ROOT), "阶段代码重复");
        unique(outline.stages(), CourseImportOutline.Stage::order, "阶段顺序重复");
        require(outline.stages().stream().anyMatch(stage -> stage.order() == 1), "课程大纲缺少第 1 阶段");
        for (var stage : outline.stages()) {
            unique(stage.modules(), CourseImportOutline.Module::order, "模块顺序重复");
            for (var module : stage.modules()) {
                require(moduleCodes.add(module.code().toUpperCase(Locale.ROOT)), "模块代码重复");
                unique(module.nodes(), CourseImportOutline.Node::order, "节点顺序重复");
                for (var node : module.nodes()) {
                    require(nodeCodes.add(node.code().toUpperCase(Locale.ROOT)), "节点代码重复");
                    require(sourceIds.containsAll(node.sourceIds()), "大纲引用了未知课程来源");
                    for (var video : node.videoResources()) {
                        require(validBvid(video.bvid()) && video.page() >= 1 && video.title() != null
                                        && !video.title().isBlank() && (video.durationSeconds() == null || video.durationSeconds() >= 0),
                                "大纲视频资源无效");
                    }
                }
            }
        }
    }

    static URI webUrl(String value) {
        URI uri = URI.create(value);
        require(("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                && uri.getHost() != null && uri.getUserInfo() == null, "课程来源必须使用有效的 HTTP 或 HTTPS URL");
        return uri;
    }

    private static boolean validBvid(String value) {
        return value != null && BVID.matcher(value).matches();
    }

    private static <T, K> void unique(List<T> values, Function<T, K> key, String message) {
        var keys = new HashSet<K>();
        require(values.stream().map(key).allMatch(keys::add), message);
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalArgumentException(message);
        }
    }
}
