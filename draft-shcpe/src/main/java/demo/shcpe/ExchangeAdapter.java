package demo.shcpe;

import com.fasterxml.jackson.databind.ObjectMapper;
import demo.api.Exchange;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.UUID;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;

@DubboService
public class ExchangeAdapter implements Exchange {
    private static final Logger log = LoggerFactory.getLogger(ExchangeAdapter.class);
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofMillis(700)).build();
    private final URI endpoint;

    public ExchangeAdapter(@Value("${mock.port}") int port) {
        endpoint = URI.create("http://127.0.0.1:" + port + "/mock/v1/transfers");
    }

    record Transfer(String requestId, String billNo, String amountFen) {}
    record Ack(String requestId, String acceptanceNo, String status) {}

    @Override
    public String submit(String commandNo, String ticket, String amount, String traceId) {
        if (!UUID.fromString(commandNo).toString().equals(commandNo)
                || !UUID.fromString(traceId).toString().equals(traceId)
                || !ticket.matches("DEMO[0-9]{3}") || !amount.matches("[0-9]{1,18}[.][0-9]{2}"))
            throw new IllegalArgumentException("Invalid demo transfer");
        String fen = new BigDecimal(amount).movePointRight(2).toBigIntegerExact().toString();
        try {
            var transfer = new Transfer(commandNo,ticket,fen);
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(2))
                    .header("Content-Type","application/json").header("X-Trace-Id",traceId)
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(transfer))).build();
            var response = client.send(request,HttpResponse.BodyHandlers.ofString());
            log.info("traceId={} commandNo={} mockHttp={}",traceId,commandNo,response.statusCode());
            if (response.statusCode()!=202) throw new IllegalStateException("Unexpected exchange response");
            var ack = json.readValue(response.body(),Ack.class);
            if (!commandNo.equals(ack.requestId()) || !"ACCEPTED".equals(ack.status())
                    || ack.acceptanceNo()==null || !UUID.fromString(ack.acceptanceNo()).toString().equals(ack.acceptanceNo()))
                throw new IllegalStateException("Mismatched acknowledgement");
            return ack.acceptanceNo();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Submission interrupted",e);
        } catch (IOException e) {
            log.warn("traceId={} commandNo={} mock transport failed",traceId,commandNo,e);
            throw new IllegalStateException("Exchange unavailable",e);
        }
    }
}
