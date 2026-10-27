package com.scholarmba.robotrunner.docker;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Component
public class DockerRobotExecutor implements RobotExecutor {

    public static final int BUNDLE_VERIFICATION_EXIT_CODE = 86;
    private static final String VERIFIED_BOOTSTRAP = """
            import ast, base64, binascii, hashlib, io, json, os, pathlib, posixpath, re, signal, sys, time

            def fail(message):
                print("verified bundle rejected: " + message, file=sys.stderr)
                raise SystemExit(86)

            signal.signal(signal.SIGALRM, lambda *_: fail("preparation timeout"))
            signal.setitimer(signal.ITIMER_REAL, float(os.environ["PREPARATION_TIMEOUT_SECONDS"]))

            limit = int(os.environ["MAX_SERIALIZED_BUNDLE_BYTES"])
            raw = sys.stdin.buffer.read(limit + 1)
            if len(raw) > limit:
                fail("serialized size")
            try:
                bundle = json.loads(raw)
            except Exception:
                fail("json")
            if not isinstance(bundle, dict) or bundle.get("schemaVersion") != 1 or not isinstance(bundle.get("resources"), list):
                fail("schema")
            def check_expiration():
                expiry = bundle.get("expiresAtEpochMilli")
                if not isinstance(expiry, int) or expiry <= time.time() * 1000:
                    fail("authorization expired")
            check_expiration()
            entries = [("suite", bundle.get("suite"))] + [("resource", value) for value in bundle["resources"]]
            if len(entries) > int(os.environ["MAX_BUNDLE_FILES"]):
                fail("file count")
            seen, verified, total = set(), [], 0
            for kind, entry in entries:
                if not isinstance(entry, dict):
                    fail("entry")
                value = entry.get("path")
                try:
                    path = pathlib.PurePosixPath(value)
                except Exception:
                    fail("path")
                if not isinstance(value, str) or not value or "\\\\" in value or str(path) != value or path.is_absolute() or ".." in path.parts or "." in path.parts or len(path.parts) > int(os.environ["MAX_PATH_DEPTH"]):
                    fail("path")
                if kind == "suite" and (len(path.parts) != 1 or path.suffix != ".robot"):
                    fail("suite path")
                if kind == "resource" and path.suffix not in (".robot", ".resource"):
                    fail("resource path")
                key = (kind, str(path))
                if key in seen:
                    fail("duplicate")
                seen.add(key)
                try:
                    content = base64.b64decode(entry.get("base64Content", ""), validate=True)
                except (binascii.Error, ValueError, TypeError):
                    fail("base64")
                if len(content) != entry.get("byteSize") or hashlib.sha256(content).hexdigest() != entry.get("sha256"):
                    fail("integrity")
                total += len(content)
                if total > int(os.environ["MAX_RAW_BUNDLE_BYTES"]):
                    fail("raw size")
                verified.append((kind, path, content))
            # Parsing does not import/execute Robot content. Resolve every static Robot dependency
            # against the verified bytes; never search image/site-package paths for Robot resources.
            from robot.api import get_model
            available = {"resources/" + str(path) for kind, path, content in verified if kind == "resource"}
            normalize = lambda value: re.sub(r"[ _]", "", value).lower().split(".")[-1]
            for kind, path, content in verified:
                try:
                    model = get_model(io.StringIO(content.decode("utf-8")))
                    location = ("specs/" if kind == "suite" else "resources/") + str(path)
                    for node in ast.walk(model):
                        if getattr(node, "errors", ()):
                            fail("Robot syntax")
                        node_type = type(node).__name__
                        if node_type == "ResourceImport":
                            name = node.name
                            if not name or any(c in name for c in ("$", "%", "\\\\")) or name.startswith("/"):
                                fail("dynamic or absolute resource")
                            resolved = posixpath.normpath(posixpath.join(posixpath.dirname(location), name))
                            if resolved not in available:
                                fail("resource outside verified closure")
                        elif node_type == "LibraryImport":
                            if node.name not in {"Browser", "BuiltIn", "Collections", "String", "DateTime"} or node.args:
                                fail("unapproved external library")
                        elif node_type == "VariablesImport":
                            fail("external variable file")
                        # Also catches imports nested in Run Keyword arguments. Certified resource
                        # code remains trusted; dynamic import mechanisms are not supported here.
                        if any(normalize(token.value) in {"importresource", "importlibrary", "importvariables", "evaluate"}
                               for token in getattr(node, "tokens", ())):
                            fail("dynamic dependency operation")
                except SystemExit:
                    raise
                except Exception:
                    fail("Robot dependency analysis")
            root = pathlib.Path("/execution")
            for kind, path, content in verified:
                parent = root / ("specs" if kind == "suite" else "resources")
                target = parent.joinpath(*path.parts)
                target.parent.mkdir(parents=True, exist_ok=True)
                try:
                    with target.open("xb") as output:
                        output.write(content)
                except Exception:
                    fail("reconstruction")
            suite = str(verified[0][1])
            os.chdir("/execution/specs")
            check_expiration()
            signal.setitimer(signal.ITIMER_REAL, 0)
            os.execvp("robot", ["robot", "--outputdir", os.environ["OUTPUT_DIR"], "--output", "output.xml",
                       "--log", "log.html", "--report", "report.html", suite])
            """;

    private final RobotRunnerProperties properties;

    public DockerRobotExecutor(RobotRunnerProperties properties) {
        this.properties = properties;
    }

    @Override
    public DockerExecutionResult execute(UUID executionId, String suite, String baseUrl, Path resultDirectory) throws Exception {
        Path e2eRoot = properties.getE2eDirectory().toAbsolutePath().normalize();
        Path tests = e2eRoot.resolve("tests");
        Path resources = e2eRoot.resolve("resources");
        Files.createDirectories(resultDirectory);
        if (hasText(properties.getResultsVolume())) {
            Files.setPosixFilePermissions(
                    resultDirectory,
                    PosixFilePermissions.fromString("rwxrwxrwx")
            );
        }

        String containerName = "edupilot-robot-" + executionId;
        List<String> command = dockerRunCommand(
                executionId,
                containerName,
                suite,
                baseUrl,
                tests,
                resources,
                resultDirectory.toAbsolutePath().normalize()
        );

        Process process = null;
        CompletableFuture<String> logsFuture = null;
        try {
            process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            Process runningProcess = process;
            logsFuture = CompletableFuture.supplyAsync(
                    () -> readBounded(runningProcess.getInputStream(), properties.getMaxLogBytes())
            );

            boolean finished = process.waitFor(properties.getTimeout().toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                stopContainer(containerName);
                process.waitFor(10, TimeUnit.SECONDS);
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
                return new DockerExecutionResult(null, true, awaitLogs(logsFuture));
            }
            return new DockerExecutionResult(process.exitValue(), false, awaitLogs(logsFuture));
        } finally {
            removeContainer(containerName);
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    @Override
    public DockerExecutionResult executeVerified(UUID executionId, String suite, String baseUrl,
                                                 Path resultDirectory, byte[] bundle) throws Exception {
        Files.createDirectories(resultDirectory);
        if (hasText(properties.getResultsVolume())) {
            Files.setPosixFilePermissions(resultDirectory, PosixFilePermissions.fromString("rwxrwxrwx"));
        }
        String containerName = "edupilot-robot-verified-" + executionId;
        List<String> command = verifiedDockerRunCommand(executionId, containerName, baseUrl,
                resultDirectory.toAbsolutePath().normalize());
        Process process = null;
        CompletableFuture<String> logsFuture = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            Process runningProcess = process;
            logsFuture = CompletableFuture.supplyAsync(
                    () -> readBounded(runningProcess.getInputStream(), properties.getMaxLogBytes()));
            long deadline = System.nanoTime() + properties.getTimeout().toNanos();
            CompletableFuture<Void> transmission = CompletableFuture.runAsync(() -> {
                try (var input = runningProcess.getOutputStream()) { input.write(bundle); }
                catch (IOException exception) { throw new java.io.UncheckedIOException(exception); }
            });
            try {
                transmission.get(properties.getVerifiedPreparationTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException exception) {
                stopContainer(containerName);
                process.destroyForcibly();
                throw new IOException("Verified bundle transmission timed out", exception);
            }
            long remaining = Math.max(0L, deadline - System.nanoTime());
            boolean finished = process.waitFor(remaining, TimeUnit.NANOSECONDS);
            if (!finished) {
                stopContainer(containerName);
                process.waitFor(10, TimeUnit.SECONDS);
                if (process.isAlive()) process.destroyForcibly();
                return new DockerExecutionResult(null, true, awaitLogs(logsFuture));
            }
            return new DockerExecutionResult(process.exitValue(), false, awaitLogs(logsFuture));
        } finally {
            removeContainer(containerName);
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    List<String> dockerRunCommand(
            UUID executionId,
            String containerName,
            String suite,
            String baseUrl,
            Path tests,
            Path resources,
            Path results
    ) {
        List<String> command = new ArrayList<>(List.of(
                "docker", "run", "--rm", "--name", containerName,
                "--network", properties.getDockerNetwork(),
                "--user", "1000:1000",
                "--read-only",
                "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges",
                "--pids-limit", "256",
                "--cpus", "1.5",
                "--memory", "1g",
                "--shm-size", "512m",
                "--tmpfs", "/tmp:rw,noexec,nosuid,size=128m",
                "--env", "BASE_URL=" + baseUrl,
                "--env", "BROWSER=" + properties.getBrowser(),
                "--env", "HEADLESS=" + properties.isHeadless(),
                "--mount", suitesMount(tests),
                "--mount", resourcesMount(resources),
                "--mount", resultsMount(results),
                "--workdir", "/tests/specs",
                "--entrypoint", "robot",
                properties.getImage(),
                "--outputdir", resultsOutputDirectory(executionId),
                "--output", "output.xml",
                "--log", "log.html",
                "--report", "report.html",
                "/tests/specs/" + suite
        ));
        return List.copyOf(command);
    }

    List<String> verifiedDockerRunCommand(UUID executionId, String containerName, String baseUrl, Path results) {
        long serializedLimit = properties.getVerifiedMaxBundleBytes() * 2L + 65_536L;
        List<String> command = new ArrayList<>(List.of(
                "docker", "run", "--rm", "-i", "--name", containerName,
                "--network", properties.getDockerNetwork(),
                "--user", "1000:1000", "--read-only", "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges", "--pids-limit", "256",
                "--cpus", "1.5", "--memory", "1g", "--shm-size", "512m",
                "--tmpfs", "/tmp:rw,noexec,nosuid,size=128m",
                "--tmpfs", "/execution:rw,noexec,nosuid,uid=1000,gid=1000,mode=0700,size=" + (properties.getVerifiedMaxBundleBytes() + 1_048_576L),
                "--env", "BASE_URL=" + baseUrl,
                "--env", "BROWSER=" + properties.getBrowser(),
                "--env", "HEADLESS=" + properties.isHeadless(),
                "--env", "OUTPUT_DIR=/results",
                "--env", "MAX_SERIALIZED_BUNDLE_BYTES=" + serializedLimit,
                "--env", "MAX_RAW_BUNDLE_BYTES=" + properties.getVerifiedMaxBundleBytes(),
                "--env", "MAX_BUNDLE_FILES=" + (properties.getVerifiedMaxResources() + 1),
                "--env", "MAX_PATH_DEPTH=" + properties.getVerifiedMaxPathDepth(),
                "--env", "PREPARATION_TIMEOUT_SECONDS=" + (properties.getVerifiedPreparationTimeout().toMillis() / 1000.0),
                "--mount", verifiedResultsMount(executionId, results),
                "--workdir", "/tmp", "--entrypoint", "python3",
                properties.getImage(), "-c", VERIFIED_BOOTSTRAP
        ));
        return List.copyOf(command);
    }

    private String verifiedResultsMount(UUID executionId, Path results) {
        if (hasText(properties.getResultsVolume())) {
            // Do not expose other executions, replay markers or integrity manifests to this worker.
            return "type=volume,source=" + properties.getResultsVolume()
                    + ",target=/results,volume-subpath=" + executionId;
        }
        return bindMount(results, "/results", false);
    }

    private String bindMount(Path source, String target, boolean readOnly) {
        return "type=bind,source=" + source.toAbsolutePath().normalize()
                + ",target=" + target + (readOnly ? ",readonly" : "");
    }

    private String suitesMount(Path tests) {
        return volumeOrBindMount(properties.getSuitesVolume(), tests, "/tests/specs", true);
    }

    private String resourcesMount(Path resources) {
        return volumeOrBindMount(properties.getResourcesVolume(), resources, "/tests/resources", true);
    }

    private String resultsMount(Path results) {
        if (hasText(properties.getResultsVolume())) {
            return "type=volume,source=" + properties.getResultsVolume() + ",target=/results-root";
        }
        return bindMount(results, "/results", false);
    }

    private String volumeOrBindMount(String volume, Path path, String target, boolean readOnly) {
        if (hasText(volume)) {
            return "type=volume,source=" + volume + ",target=" + target
                    + (readOnly ? ",readonly" : "");
        }
        return bindMount(path, target, readOnly);
    }

    private String resultsOutputDirectory(UUID executionId) {
        return hasText(properties.getResultsVolume())
                ? "/results-root/" + executionId
                : "/results";
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private void stopContainer(String containerName) {
        runCleanupCommand(List.of("docker", "stop", "--time", "5", containerName));
    }

    private void removeContainer(String containerName) {
        runCleanupCommand(List.of("docker", "rm", "--force", containerName));
    }

    private void runCleanupCommand(List<String> command) {
        try {
            Process cleanup = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            cleanup.waitFor(10, TimeUnit.SECONDS);
            if (cleanup.isAlive()) {
                cleanup.destroyForcibly();
            }
        } catch (IOException exception) {
            // Le résultat principal conservera l'erreur de lancement Docker.
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private String awaitLogs(CompletableFuture<String> logsFuture) {
        try {
            return logsFuture.get(10, TimeUnit.SECONDS);
        } catch (Exception exception) {
            return "Logs Docker indisponibles";
        }
    }

    private String readBounded(InputStream inputStream, int maximumBytes) {
        try (inputStream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            boolean truncated = false;
            while ((read = inputStream.read(buffer)) != -1) {
                int remaining = maximumBytes - output.size();
                if (remaining > 0) {
                    output.write(buffer, 0, Math.min(read, remaining));
                }
                if (read > remaining) {
                    truncated = true;
                }
            }
            String logs = output.toString(StandardCharsets.UTF_8);
            return truncated ? logs + System.lineSeparator() + "[logs tronques]" : logs;
        } catch (IOException exception) {
            return "Logs Docker indisponibles";
        }
    }
}
