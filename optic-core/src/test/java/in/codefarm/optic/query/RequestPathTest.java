package in.codefarm.optic.query;

import static in.codefarm.optic.query.TracePaths.failedRequest;
import static in.codefarm.optic.query.TracePaths.request;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.testing.Fixtures;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RequestPathTest {

    @Test
    void ordersStepsByCallAndDescribesThem() {
        RequestPath path = request(100, "201")
                .component("service", "http", "OrderService.place", 5, 90)
                .component("late", "service", "OrderStore.save", 60, 10)
                .component("early", "service", "ProductCatalog.find", 10, 10)
                .span(
                        "observed",
                        "service",
                        "pricing",
                        SpanKind.INTERNAL,
                        30,
                        5,
                        null,
                        Map.of("class", "com.shop.Pricing", "method", "quote"))
                .path();

        assertThat(path.steps())
                .extracting(PathStep::name)
                .containsExactly(
                        "http post /api/orders",
                        "OrderService.place",
                        "ProductCatalog.find",
                        "pricing",
                        "OrderStore.save");
        assertThat(path.steps()).extracting(PathStep::index).containsExactly(0, 1, 2, 3, 4);
        assertThat(path.statusCode()).isEqualTo("201");
        PathStep service = path.steps().get(1);
        assertThat(service.title()).isEqualTo("OrderService");
        assertThat(service.subtitle()).isEqualTo("place");
        assertThat(service.type()).isEqualTo(StepType.SERVICE);
        assertThat(service.method()).isEqualTo("com.shop.OrderService.place");
        assertThat(service.calledBy()).isEqualTo("http post /api/orders");
        PathStep observed = path.steps().get(3);
        assertThat(observed.type()).isEqualTo(StepType.OBSERVED);
        assertThat(observed.method()).isEqualTo("com.shop.Pricing.quote");
        assertThat(observed.title()).isEqualTo("pricing");
    }

    @Test
    void ownTimeCountsOverlappingChildrenOnce() {
        RequestPath path = request(100, "200")
                .component("service", "http", "S.run", 0, 100)
                .component("a", "service", "A.run", 10, 40)
                .component("b", "service", "B.run", 30, 40)
                .path();

        // Children cover 10 to 70.
        assertThat(path.steps().get(1).ownTime()).isEqualTo(Duration.ofMillis(40));
    }

    @Test
    void ownTimeIgnoresAsyncWorkAfterTheCallReturned() {
        RequestPath path = request(100, "200")
                .component("service", "http", "S.run", 0, 20)
                .component("async", "service", "A.run", 10, 500)
                .path();

        assertThat(path.steps().get(1).ownTime()).isEqualTo(Duration.ofMillis(10));
    }

    @Test
    void repeatedSiblingsBecomeOneStepWithTheirChildren() {
        var trace = request(400, "200").component("service", "http", "CartService.load", 0, 400);
        for (int i = 0; i < 5; i++) {
            trace.component("item" + i, "service", "ItemService.find", 10 + i * 60, 40 + i)
                    .component("repo" + i, "item" + i, "ItemRepository.findById", 11 + i * 60, 40);
        }

        RequestPath path = trace.path();

        assertThat(path.steps()).hasSize(4);
        PathStep items = path.steps().get(2);
        assertThat(items.calls()).isEqualTo(5);
        assertThat(items.duration()).isEqualTo(Duration.ofMillis(210));
        assertThat(items.average()).isEqualTo(Duration.ofMillis(42));
        assertThat(items.slowest()).isEqualTo(Duration.ofMillis(44));
        assertThat(path.steps().get(3).calls()).isEqualTo(5);
        assertThat(path.stepOf("item3")).contains(items);
        assertThat(path.headline().kind()).isEqualTo(PathHeadline.Kind.REPEATED);
        assertThat(path.headline().step().name()).isEqualTo("ItemRepository.findById");
    }

    @Test
    void failedCallsAndCallsToDifferentHostsAreNotMerged() {
        RequestPath path = request(400, "200")
                .component("service", "http", "S.run", 0, 400)
                .component("ok1", "service", "A.run", 10, 10)
                .component("bad", "service", "A.run", 30, 10, "IOException")
                .component("ok2", "service", "A.run", 50, 10)
                .call("x", "service", "x.example.com", 70, 10, null)
                .call("y", "service", "y.example.com", 90, 10, null)
                .path();

        assertThat(path.steps().get(1).children()).extracting(PathStep::calls).containsExactly(2, 1, 1, 1);
    }

    @Test
    void marksWhereAFailureStartedAndWhoPassedItOn() {
        RequestPath path = failedRequest(100, "504")
                .component("service", "http", "S.pay", 0, 100, "TimeoutException")
                .component("fine", "service", "A.run", 1, 5)
                .call("call", "service", "payments.example.com", 10, 80, "TimeoutException")
                .path();

        StepFailure passedOn = path.steps().get(1).failure();
        StepFailure origin = path.steps().get(3).failure();
        assertThat(passedOn).isNotNull().matches(StepFailure::passedOn);
        assertThat(origin).isNotNull();
        assertThat(origin.origin()).isTrue();
        assertThat(origin.handled()).isFalse();
        assertThat(origin.shortType()).isEqualTo("Timeout");
        assertThat(path.headline().kind()).isEqualTo(PathHeadline.Kind.FAILED_CALL);
        assertThat(path.headline().step().target()).isEqualTo("payments.example.com");
        assertThat(path.headline().caller()).isEqualTo(path.steps().get(1));
    }

    @Test
    void failureThatTheCallerHandledDoesNotFailTheRequest() {
        RequestPath path = request(100, "200")
                .component("service", "http", "ProductService.details", 0, 100)
                .component("client", "service", "ReviewClient.fetch", 10, 50, "ResourceAccessException")
                .call("call", "client", "reviews", 11, 40, "ResourceAccessException")
                .path();

        assertThat(path.headline().kind()).isEqualTo(PathHeadline.Kind.HANDLED);
        assertThat(path.headline().step().name()).isEqualTo("ReviewClient.fetch");
    }

    @Test
    void errorTurnedIntoAResponseIsAnsweredByTheFramework() {
        RequestPath path = request(100, "404")
                .component("controller", "http", "OrderController.get", 0, 100, "OrderNotFoundException")
                .path();

        assertThat(path.headline().kind()).isEqualTo(PathHeadline.Kind.ANSWERED);
        assertThat(path.statusCode()).isEqualTo("404");
    }

    @Test
    void requestWithoutAFailedStepFailedItself() {
        RequestPath path =
                failedRequest(100, "503").component("c", "http", "C.get", 0, 90).path();

        assertThat(path.headline().kind()).isEqualTo(PathHeadline.Kind.FAILED);
        assertThat(path.headline().step().type()).isEqualTo(StepType.SERVER);
    }

    @Test
    void waitingTimeCountsParallelCallsOnce() {
        RequestPath path = request(100, "200")
                .component("service", "http", "S.run", 0, 100)
                .call("a", "service", "a", 10, 50, null)
                .call("b", "service", "b", 20, 60, null)
                .path();

        assertThat(path.waiting()).isEqualTo(Duration.ofMillis(70));
        assertThat(path.inside()).isEqualTo(Duration.ofMillis(30));
        assertThat(path.headline().kind()).isEqualTo(PathHeadline.Kind.WAITED);
    }

    @Test
    void slowestStepIsTheHeadlineOtherwise() {
        RequestPath path = request(100, "200")
                .component("service", "http", "S.run", 0, 100)
                .component("a", "service", "A.run", 10, 80)
                .path();

        assertThat(path.headline().kind()).isEqualTo(PathHeadline.Kind.SLOWEST);
        assertThat(path.headline().step().name()).isEqualTo("A.run");
    }

    @Test
    void networkTargetFallsBackToTheSpanName() {
        RequestPath path = request(100, "200")
                .span("a", "http", "a", SpanKind.CLIENT, 1, 1, null, Map.of("server.address", "db"))
                .span("b", "http", "b", SpanKind.CLIENT, 3, 1, null, Map.of("client.name", "none"))
                .path();

        assertThat(path.steps()).extracting(PathStep::target).containsExactly(null, "db", "b");
    }

    @Test
    void reportsDroppedCallsAndIgnoresBadValues() {
        RequestPath path = request(100, "200")
                .span("a", "http", "a", SpanKind.INTERNAL, 1, 1, null, Map.of("optic.components.dropped", "54"))
                .span("b", "http", "b", SpanKind.INTERNAL, 3, 1, null, Map.of("optic.components.dropped", "***"))
                .path();

        assertThat(path.droppedCalls()).isEqualTo(54);
    }

    @Test
    void stepsNameTheApplicationThatRanThem() {
        RequestPath path = request(100, "200")
                .component("service", "http", "S.run", 0, 90)
                .call("call", "service", "stock", 10, 50, null)
                .from(new InstanceId("stock", "host-c", 8080, Fixtures.T0))
                .span("remote", "call", "http get /stock", SpanKind.SERVER, 15, 40, null, Map.of())
                .path();

        assertThat(path.spansServices()).isTrue();
        assertThat(path.steps().getLast().application()).isEqualTo("stock");
    }

    @Test
    void describesEveryServiceOfTheRequest() {
        RequestPath path = request(100, "200")
                .component("place", "http", "Orders.place", 0, 99)
                .call("call", "place", "payments", 10, 60, null)
                .from(new InstanceId("payments", "host-p", 8080, Fixtures.T0))
                .span("pay", "call", "http post /pay", SpanKind.SERVER, 15, 50, null, Map.of("status", "201"))
                .component("charge", "pay", "Gateway.charge", 16, 40)
                .component("audit", "charge", "Audit.write", 20, 5)
                .path();

        assertThat(path.visits()).extracting(ServiceVisit::name).containsExactly("shop", "payments");
        ServiceVisit shop = path.visits().getFirst();
        assertThat(shop.call()).isNull();
        assertThat(shop.inside()).isEqualTo(Duration.ofMillis(40));
        assertThat(shop.waiting()).isEqualTo(Duration.ofMillis(60));
        assertThat(shop.calls()).extracting(PathStep::target).containsExactly("payments");
        ServiceVisit payments = path.visits().getLast();
        assertThat(payments.caller()).isNotNull();
        assertThat(payments.caller().name()).isEqualTo("Orders.place");
        assertThat(payments.entry().statusCode()).isEqualTo("201");
        assertThat(payments.entry().instanceKey()).isEqualTo("payments@host-p:8080");
        assertThat(payments.classes()).isEqualTo(2);
        assertThat(payments.slowest(1)).extracting(PathStep::name).containsExactly("Gateway.charge");
        assertThat(path.mainVisit()).isEqualTo(shop);
        assertThat(path.visitOf("pay")).contains(payments);
    }

    @Test
    void openServicesSurviveTheUrl() {
        for (OpenServices open : List.of(
                OpenServices.automatic(),
                OpenServices.all(),
                OpenServices.only(Set.of()),
                OpenServices.only(Set.of("a1", "b2")))) {
            assertThat(OpenServices.parse(open.toParameter())).isEqualTo(open);
        }
    }
}
