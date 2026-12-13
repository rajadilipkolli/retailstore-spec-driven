package com.example.retailstore.performance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Consolidates Gatling output into stable performance report entry points. */
final class PerformanceReportWriter {

    private PerformanceReportWriter() {}

    static Path write(Path gatlingResults, PerformanceRunConfiguration configuration, int exitCode) throws IOException {
        Path report = latestGatlingReport(gatlingResults);
        Path output = Path.of("target", "performance-reports");
        Files.createDirectories(output);

        Path index = report.resolve("index.html");
        if (!Files.exists(index)) {
            throw new IOException("Gatling did not create index.html under " + report);
        }
        copyDirectory(report, output.resolve("gatling"));
        writeSummaryHtml(output, exitCode == 0);

        ObjectMapper mapper = new ObjectMapper();
        ObjectNode summary = mapper.createObjectNode();
        summary.put("generatedAt", Instant.now().toString());
        summary.put("baseUrl", configuration.baseUrl());
        summary.put("users", configuration.users());
        summary.put("rampSeconds", configuration.ramp().toSeconds());
        summary.put("durationSeconds", configuration.steadyState().toSeconds());
        summary.put("p95LimitMs", configuration.p95LimitMs());
        summary.put("p99LimitMs", configuration.p99LimitMs());
        summary.put("exitCode", exitCode);
        summary.put("passed", exitCode == 0);
        summary.set("environment", environment(mapper));
        summary.set("workloadMix", workloadMix(mapper));
        summary.set("gatling", gatlingMetrics(mapper, index));
        summary.put("gatlingReport", report.toString());
        mapper.writerWithDefaultPrettyPrinter()
                .writeValue(output.resolve("summary.json").toFile(), summary);
        return output;
    }

    /** Adds the Playwright browser-smoke result to the consolidated report. */
    static boolean addPlaywrightResult(Path playwrightSummary, String failure) throws IOException {
        Path summaryPath = Path.of("target", "performance-reports", "summary.json");
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode summary = (ObjectNode) mapper.readTree(summaryPath.toFile());
        ObjectNode playwright = mapper.createObjectNode();
        if (Files.exists(playwrightSummary)) {
            // A terminated process may have been interrupted while writing its summary.
            try {
                if (mapper.readTree(playwrightSummary.toFile()) instanceof ObjectNode browserSummary) {
                    playwright = browserSummary;
                }
            } catch (IOException exception) {
                playwright.put("error", "Browser summary could not be read.");
            }
        }
        if (!failure.isEmpty()) {
            playwright.put("passed", false);
            playwright.put("processError", failure);
        }
        if (!playwright.has("passed")) {
            playwright.put("passed", false);
            if (!playwright.has("error")) {
                playwright.put("error", "Browser summary is missing or incomplete.");
            }
        }
        summary.set("playwright", playwright);
        summary.put(
                "passed",
                summary.path("passed").asBoolean() && playwright.path("passed").asBoolean());
        mapper.writerWithDefaultPrettyPrinter().writeValue(summaryPath.toFile(), summary);
        writeSummaryHtml(
                Objects.requireNonNull(summaryPath.getParent()),
                summary.path("passed").asBoolean());
        return playwright.path("passed").asBoolean();
    }

    private static ObjectNode gatlingMetrics(ObjectMapper mapper, Path index) throws IOException {
        Pattern rowPattern = Pattern.compile("<tr id=\"(ROOT|req_[^\"]+)\"[^>]*>(.*?)</tr>", Pattern.DOTALL);
        Pattern namePattern = Pattern.compile("class=\"ellipsed-name\">([^<]+)</span>", Pattern.DOTALL);
        Pattern cellPattern = Pattern.compile("class=\"value[^\"]*col-(\\d+)[^\"]*\">([0-9.,]+)</td>", Pattern.DOTALL);
        ObjectNode gatling = mapper.createObjectNode();
        ArrayNode requests = mapper.createArrayNode();
        Matcher rows = rowPattern.matcher(Files.readString(index));
        while (rows.find()) {
            String body = rows.group(2);
            Matcher name = namePattern.matcher(body);
            Map<Integer, String> cells = new HashMap<>();
            Matcher cell = cellPattern.matcher(body);
            while (cell.find()) {
                cells.put(Integer.parseInt(cell.group(1)), cell.group(2).replace(",", ""));
            }
            if (!name.find() || !cells.containsKey(2) || !cells.containsKey(14)) {
                continue;
            }
            ObjectNode request = mapper.createObjectNode();
            request.put("id", rows.group(1));
            request.put("name", name.group(1).trim());
            request.put("total", number(cells, 2));
            request.put("ok", number(cells, 3));
            request.put("ko", number(cells, 4));
            request.put("koPercent", number(cells, 5));
            request.put("requestsPerSecond", number(cells, 6));
            request.put("minMs", number(cells, 7));
            request.put("p50Ms", number(cells, 8));
            request.put("p75Ms", number(cells, 9));
            request.put("p95Ms", number(cells, 10));
            request.put("p99Ms", number(cells, 11));
            request.put("maxMs", number(cells, 12));
            request.put("meanMs", number(cells, 13));
            request.put("stdDevMs", number(cells, 14));
            requests.add(request);
            if (rows.group(1).equals("ROOT")) {
                gatling.set("global", request);
            }
        }
        if (requests.isEmpty()) {
            throw new IOException("Could not extract Gatling metrics from " + index);
        }
        gatling.set("requests", requests);
        return gatling;
    }

    private static double number(Map<Integer, String> cells, int column) {
        return Double.parseDouble(cells.getOrDefault(column, "0"));
    }

    private static ObjectNode workloadMix(ObjectMapper mapper) {
        ObjectNode mix = mapper.createObjectNode();
        mix.put("loginPage", 10);
        mix.put("login", 10);
        mix.put("register", 5);
        mix.put("forgotPassword", 5);
        mix.put("dashboard", 20);
        mix.put("catalog", 15);
        mix.put("stockAdjustment", 5);
        mix.put("suppliers", 10);
        mix.put("alerts", 10);
        mix.put("accountApproval", 10);
        return mix;
    }

    private static ObjectNode environment(ObjectMapper mapper) throws IOException {
        ObjectNode environment = mapper.createObjectNode();
        environment.put("os", System.getProperty("os.name"));
        environment.put("osArch", System.getProperty("os.arch"));
        environment.put("javaVersion", System.getProperty("java.version"));
        environment.put("cpus", Runtime.getRuntime().availableProcessors());
        environment.put("maxHeapMiB", Runtime.getRuntime().maxMemory() / 1024 / 1024);
        environment.put("nodeVersion", command("node", "--version"));
        environment.put("gitRevision", command("git", "rev-parse", "HEAD"));
        environment.put("postgresImage", "postgres:19-alpine");
        environment.put("mailpitImage", "axllent/mailpit:v1.35");
        return environment;
    }

    private static String command(String... command) throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "UNKNOWN";
            }
            return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Command interrupted: " + String.join(" ", command), exception);
        }
    }

    private static void copyDirectory(Path source, Path destination) throws IOException {
        if (Files.exists(destination)) {
            try (Stream<Path> paths = Files.walk(destination)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.delete(path);
                    } catch (IOException exception) {
                        throw new UncheckedIOException(exception);
                    }
                });
            }
        }
        try (Stream<Path> paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                Path target = destination.resolve(source.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static Path latestGatlingReport(Path results) throws IOException {
        try (Stream<Path> directories = Files.list(results)) {
            return directories
                    .filter(Files::isDirectory)
                    .max(Comparator.comparing(path -> path.toFile().lastModified()))
                    .orElseThrow(() -> new IOException("Gatling did not create a report under " + results));
        }
    }

    private static void writeSummaryHtml(Path output, boolean passed) throws IOException {
        Files.writeString(output.resolve("summary.html"), """
                <!doctype html>
                <html lang="en">
                <head><meta charset="utf-8"><title>Retail Store performance summary</title></head>
                <body>
                  <h1>Retail Store performance summary</h1>
                  <p>Status: <strong>%s</strong></p>
                  <p><a href="gatling/index.html">Open detailed Gatling report</a></p>
                  <p>See <code>summary.json</code> for thresholds, metrics, and environment metadata.</p>
                </body>
                </html>
                """.formatted(passed ? "PASS" : "FAIL"));
    }
}
