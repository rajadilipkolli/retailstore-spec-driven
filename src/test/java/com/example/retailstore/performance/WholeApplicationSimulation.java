package com.example.retailstore.performance;

import static io.gatling.javaapi.core.CoreDsl.css;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.group;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.rampUsers;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.core.CoreDsl.substring;
import static io.gatling.javaapi.http.HttpDsl.header;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.Assertion;
import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.CheckBuilder;
import io.gatling.javaapi.core.PopulationBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
import java.util.ArrayList;
import java.util.List;

/** Complete weighted protocol workload for the approved whole-application baseline. */
public class WholeApplicationSimulation extends Simulation {

    private final PerformanceRunConfiguration configuration = PerformanceRunConfiguration.fromSystemProperties();

    private final HttpProtocolBuilder protocol = http.baseUrl(configuration.baseUrl())
            .acceptHeader("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .acceptLanguageHeader("en-US,en;q=0.9")
            .userAgentHeader("RetailStore-Performance")
            .header("X-Performance-Token", configuration.runnerToken())
            .disableCaching();

    private final ChainBuilder loadLogin = exec(http("Load login page")
            .get("/login")
            .check(status().is(200), substring("VAADIN").exists()));

    private final ChainBuilder login = exec(http("Load login for CSRF")
                    .get("/login")
                    .check(status().is(200), css("meta[name=_csrf]", "content").saveAs("csrf")))
            .exec(http("Submit login")
                    .post("/login")
                    .asFormUrlEncoded()
                    .formParam("username", "perf-admin@example.test")
                    .formParam("password", "Performance123!")
                    .formParam("_csrf", "#{csrf}")
                    .disableFollowRedirect()
                    .check(status().is(302), header("Location").is("/dashboard")))
            .exec(http("Load authenticated CSRF")
                    .get("/dashboard")
                    .check(status().is(200), css("meta[name=_csrf]", "content").saveAs("csrf")));

    private final ChainBuilder dashboard = exec(http("Load dashboard")
            .get("/dashboard")
            .check(status().is(200), substring("VAADIN").exists()));

    {
        List<Flow> flows = List.of(
                new Flow("Public login page", 10, loadLogin, false),
                new Flow("Login", 10, login, false),
                new Flow("Register account", 5, action("Register account", "/register"), true),
                new Flow(
                        "Forgot password",
                        5,
                        action(
                                "Forgot password",
                                "/forgot-password",
                                jsonPath("$.message")
                                        .is("If an account exists for that email, a reset link has been sent."),
                                jsonPath("$.mailAccepted").ofBoolean().is(true)),
                        true),
                new Flow("Browse dashboard", 20, dashboard, true),
                new Flow("Product catalog", 15, action("Browse catalog", "/catalog"), true),
                new Flow("Stock adjustment", 5, action("Adjust stock", "/adjust-stock"), true),
                new Flow("Suppliers", 10, action("Browse suppliers", "/suppliers"), true),
                new Flow("Alert review", 10, action("Review alert", "/review-alert"), true),
                new Flow(
                        "Account approval",
                        10,
                        action(
                                "Approve account",
                                "/approve-account",
                                jsonPath("$.outcome").is("APPROVED"),
                                jsonPath("$.notificationSent").ofBoolean().is(true)),
                        true));

        int[] users = allocateUsers(
                configuration.users(), flows.stream().map(Flow::weight).toList());
        List<PopulationBuilder> populations = new ArrayList<>();
        List<Assertion> assertions = new ArrayList<>(List.of(
                global().failedRequests().count().is(0L),
                global().responseTime().percentile3().lte(configuration.p95LimitMs()),
                global().responseTime().percentile4().lte(configuration.p99LimitMs())));
        for (int i = 0; i < flows.size(); i++) {
            if (users[i] > 0) {
                Flow flow = flows.get(i);
                populations.add(population(flow, users[i]));
                assertions.add(details(flow.name()).responseTime().percentile3().lte(configuration.p95LimitMs()));
                assertions.add(details(flow.name()).responseTime().percentile4().lte(configuration.p99LimitMs()));
            }
        }

        setUp(populations).protocols(protocol).assertions(assertions);
    }

    static int[] allocateUsers(int total, List<Integer> weights) {
        int minimum = total >= weights.size() ? 1 : 0;
        int[] users = new int[weights.size()];
        long[] quotas = new long[weights.size()];
        int remaining = total;
        for (int i = 0; i < weights.size(); i++) {
            quotas[i] = (long) total * weights.get(i);
            users[i] = Math.max(minimum, (int) (quotas[i] / 100));
            remaining -= users[i];
        }

        // Adjust the floors by quota deficit; keep every flow active when the total allows it.
        while (remaining != 0) {
            int direction = Integer.signum(remaining);
            int best = -1;
            long bestScore = Long.MIN_VALUE;
            for (int i = 0; i < users.length; i++) {
                long score = direction * (quotas[i] - 100L * users[i]);
                if ((direction > 0 || users[i] > minimum) && score > bestScore) {
                    best = i;
                    bestScore = score;
                }
            }
            users[best] += direction;
            remaining -= direction;
        }
        return users;
    }

    private PopulationBuilder population(Flow flow, int users) {
        ScenarioBuilder scenario = scenario(flow.name());
        if (flow.authenticated()) {
            scenario = scenario.exec(login);
        }
        scenario = scenario.during(configuration.steadyState())
                .on(group(flow.name()).on(flow.operation()).pause(1));
        return scenario.injectOpen(rampUsers(users).during(configuration.ramp()));
    }

    private ChainBuilder action(String name, String path, CheckBuilder... checks) {
        return exec(http(name)
                .post("/performance/actions" + path)
                .header("X-Performance-Token", configuration.runnerToken())
                .header("X-CSRF-TOKEN", "#{csrf}")
                .check(status().is(200))
                .check(checks));
    }

    private record Flow(String name, int weight, ChainBuilder operation, boolean authenticated) {}
}
