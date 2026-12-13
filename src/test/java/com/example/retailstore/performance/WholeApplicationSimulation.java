package com.example.retailstore.performance;

import static io.gatling.javaapi.core.CoreDsl.css;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.rampUsers;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.core.CoreDsl.substring;
import static io.gatling.javaapi.http.HttpDsl.header;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.PopulationBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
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
        List<PopulationBuilder> populations = List.of(
                flow("Public login page", 10, loadLogin, false),
                flow("Login", 10, login, false),
                flow("Register account", 5, action("Register account", "/register"), true),
                flow("Forgot password", 5, action("Forgot password", "/forgot-password"), true),
                flow("Browse dashboard", 20, dashboard, true),
                flow("Product catalog", 15, action("Browse catalog", "/catalog"), true),
                flow("Stock adjustment", 5, action("Adjust stock", "/adjust-stock"), true),
                flow("Suppliers", 10, action("Browse suppliers", "/suppliers"), true),
                flow("Alert review", 10, action("Review alert", "/review-alert"), true),
                flow("Account approval", 10, action("Approve account", "/approve-account"), true));

        setUp(populations)
                .protocols(protocol)
                .assertions(
                        global().failedRequests().count().is(0L),
                        global().responseTime().percentile3().lte(configuration.p95LimitMs()),
                        global().responseTime().percentile4().lte(configuration.p99LimitMs()));
    }

    private PopulationBuilder flow(String name, int percentage, ChainBuilder operation, boolean authenticated) {
        int users = Math.max(1, Math.round(configuration.users() * percentage / 100.0f));
        ScenarioBuilder scenario = scenario(name);
        if (authenticated) {
            scenario = scenario.exec(login);
        }
        scenario =
                scenario.during(configuration.steadyState()).on(exec(operation).pause(1));
        return scenario.injectOpen(rampUsers(users).during(configuration.ramp()));
    }

    private ChainBuilder action(String name, String path) {
        return exec(http(name)
                .post("/performance/actions" + path)
                .header("X-Performance-Token", configuration.runnerToken())
                .header("X-CSRF-TOKEN", "#{csrf}")
                .check(status().is(200)));
    }
}
