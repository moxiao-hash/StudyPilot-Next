package com.moxiao.studypilot.plugin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class SubprocessPluginRuntime implements PluginRuntime {
    static final int MAX_OUTPUT_BYTES = 512 * 1024;
    static final int MAX_INPUT_BYTES = 512 * 1024;
    private static final String SAFE_PATH = "/usr/bin:/bin";
    private final ObjectMapper mapper;
    private final Path python;
    private final Path runtimeDir;
    private final long timeoutNanos;

    public SubprocessPluginRuntime(
            ObjectMapper mapper,
            @Value("${studypilot.plugins.runtime-python:/opt/anaconda3/envs/studypilot-next/bin/python}") String python,
            @Value("${studypilot.plugins.runtime-dir:plugin-runtime}") String runtimeDir,
            @Value("${studypilot.plugins.timeout-seconds:5}") long timeoutSeconds
    ) {
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("插件运行超时必须为正数");
        }
        this.mapper = mapper;
        this.python = Path.of(python).toAbsolutePath().normalize();
        this.runtimeDir = PluginStorageService.resolveProjectDirectory(Path.of("").toAbsolutePath(), runtimeDir);
        this.timeoutNanos = TimeUnit.SECONDS.toNanos(timeoutSeconds);
    }

    @Override
    public Verification verify(String pluginId, Path bundle) {
        return verify(pluginId, bundle, false);
    }

    @Override
    public Verification verify(String pluginId, Path bundle, boolean smoke) {
        ProcessOutput response = smoke ? run("verify", pluginId, bundle, new byte[0], "--smoke")
                : run("verify", pluginId, bundle, new byte[0]);
        Verification result = decode(response, Verification.class);
        if (result.errors() == null || result.warnings() == null
                || (result.ok() ? response.exitCode != 0 || result.manifest() == null : response.exitCode != 1)) {
            throw upstreamFailure("插件运行时返回了无效的验证结果");
        }
        return result;
    }

    @Override
    public void initialize(String pluginId, Path bundle) {
        Result result = readResult(run("init", pluginId, bundle, new byte[0]));
        if (result.status() != 200) {
            throw upstreamFailure("插件 SQLite 初始化失败");
        }
    }

    @Override
    public Result invoke(Path bundle, Invocation request) {
        byte[] input = mapper.writeValueAsBytes(request);
        if (input.length > MAX_INPUT_BYTES) {
            throw new IllegalArgumentException("插件调用请求超过 512 KiB 大小限制");
        }
        return readResult(run("invoke", request.pluginId(), bundle, input));
    }

    private Result readResult(ProcessOutput output) {
        if (output.exitCode != 0) {
            throw upstreamFailure("插件运行时执行失败");
        }
        Result result = decode(output, Result.class);
        if (result.status() < 200 || result.status() > 599 || result.headers() == null || result.logs() == null) {
            throw upstreamFailure("插件运行时返回了无效的调用结果");
        }
        return result;
    }

    private <T> T decode(ProcessOutput output, Class<T> type) {
        try {
            T decoded = mapper.readerFor(type).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(output.stdout);
            if (decoded == null) {
                throw upstreamFailure("插件运行时返回了空结果");
            }
            return decoded;
        } catch (JacksonException failure) {
            throw upstreamFailure("插件运行时返回了无效的 JSON");
        }
    }

    private ProcessOutput run(String command, String pluginId, Path bundle, byte[] input, String... options) {
        Path bundleDir = bundle.toAbsolutePath().normalize();
        ProcessBuilder builder = new ProcessBuilder(python.toString(), "-m", "plugin_runtime.cli",
                command, "--bundle-dir", bundleDir.toString()).directory(runtimeDir.toFile());
        builder.command().addAll(java.util.List.of(options));
        Map<String, String> environment = builder.environment();
        environment.clear();
        environment.putAll(Map.of(
                "PATH", SAFE_PATH,
                "PYTHONNOUSERSITE", "1",
                "PYTHONDONTWRITEBYTECODE", "1",
                "PYTHONUTF8", "1",
                "PYTHONPATH", runtimeDir.toString(),
                "STUDYPILOT_PLUGIN_ID", pluginId,
                "STUDYPILOT_PLUGIN_DIR", bundleDir.toString()
        ));

        Process process;
        try {
            process = builder.start();
        } catch (IOException failure) {
            throw new Failure(HttpStatus.BAD_GATEWAY, "无法启动插件运行时", failure);
        }

        long started = System.nanoTime();
        var remainingOutput = new AtomicInteger(MAX_OUTPUT_BYTES);
        var exceededOutput = new AtomicBoolean();
        FutureTask<byte[]> stdout = start("stdout", () -> read(process.getInputStream(), remainingOutput,
                exceededOutput, process, true));
        FutureTask<byte[]> stderr = start("stderr", () -> read(process.getErrorStream(), remainingOutput,
                exceededOutput, process, false));
        FutureTask<Void> stdin = start("stdin", () -> {
            try (var stream = process.getOutputStream()) {
                stream.write(input);
            }
            return null;
        });

        try {
            if (!process.waitFor(remaining(started), TimeUnit.NANOSECONDS)) {
                throw new TimeoutException();
            }
            byte[] response = stdout.get(remaining(started), TimeUnit.NANOSECONDS);
            stderr.get(remaining(started), TimeUnit.NANOSECONDS);
            stdin.get(remaining(started), TimeUnit.NANOSECONDS);
            if (exceededOutput.get()) {
                throw upstreamFailure("插件运行时输出超过 512 KiB 大小限制");
            }
            return new ProcessOutput(process.exitValue(), response);
        } catch (TimeoutException failure) {
            throw new Failure(HttpStatus.GATEWAY_TIMEOUT, "插件运行超时");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new Failure(HttpStatus.SERVICE_UNAVAILABLE, "插件运行被中断");
        } catch (ExecutionException failure) {
            throw upstreamFailure(exceededOutput.get()
                    ? "插件运行时输出超过 512 KiB 大小限制" : "读取插件运行时输出失败");
        } finally {
            terminate(process);
            stdout.cancel(true);
            stderr.cancel(true);
            stdin.cancel(true);
        }
    }

    private long remaining(long started) throws TimeoutException {
        long left = timeoutNanos - (System.nanoTime() - started);
        if (left <= 0) {
            throw new TimeoutException();
        }
        return left;
    }

    private static byte[] read(InputStream input, AtomicInteger remaining, AtomicBoolean exceeded,
                               Process process, boolean retain) throws IOException {
        try (input; var output = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (remaining.addAndGet(-count) < 0) {
                    exceeded.set(true);
                    terminate(process);
                    throw new IOException("Plugin runtime output limit exceeded");
                }
                if (retain) {
                    output.write(buffer, 0, count);
                }
            }
            return output.toByteArray();
        }
    }

    private static void terminate(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        if (process.isAlive()) {
            process.destroyForcibly();
        }
    }

    private static <T> FutureTask<T> start(String stream, Callable<T> reader) {
        FutureTask<T> task = new FutureTask<>(reader);
        Thread worker = new Thread(task, "plugin-runtime-" + stream);
        worker.setDaemon(true);
        worker.start();
        return task;
    }

    private static Failure upstreamFailure(String message) {
        return new Failure(HttpStatus.BAD_GATEWAY, message);
    }

    private record ProcessOutput(int exitCode, byte[] stdout) {}
}
