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
    @Value("${DEMO_RECEIPT_TOKEN}")
    private String token;

    public ExchangeAdapter(@Value("${mock.port}") int port) {
        endpoint = URI.create("http://127.0.0.1:" + port + "/mock/v1/transfers");
    }

    record Transfer(String requestId, String billNo, String amountFen) {}
    record Ack(String requestId, String acceptanceNo, String status) {}

    @Override
    public java.util.Map<String,String> lookup(String commandNo, String traceId) {
        if (!UUID.fromString(commandNo).toString().equals(commandNo)
                || !UUID.fromString(traceId).toString().equals(traceId))
            throw new IllegalArgumentException("Invalid lookup");
        try {
            var request = HttpRequest.newBuilder(URI.create(endpoint+"/"+commandNo))
                    .timeout(Duration.ofSeconds(2)).header("X-Trace-Id",traceId)
                    .header("X-Demo-Token",token).GET().build();
            var response = client.send(request,HttpResponse.BodyHandlers.ofString());
            if (response.statusCode()!=200) throw new IllegalStateException("Lookup unavailable");
            var body = json.readTree(response.body());
            if (!commandNo.equals(body.path("requestId").asText())) throw new IllegalStateException("Wrong request");
            String status = body.path("status").asText();
            var result = new java.util.HashMap<String,String>();
            result.put("status",status);
            log.info("traceId={} commandNo={} lookup={}",traceId,commandNo,status);
            if ("NOT_FOUND".equals(status) && body.size()==2) return result;
            if (!java.util.Set.of("ACCEPTED","SUCCESS","FAILED").contains(status))
                throw new IllegalStateException("Invalid exchange status");
            result.put("ticket",body.path("billNo").asText());
            result.put("amount",new BigDecimal(body.path("amountFen").asText()).movePointLeft(2).toPlainString());
            result.put("acceptanceNo",UUID.fromString(body.path("acceptanceNo").asText()).toString());
            if (!"ACCEPTED".equals(status))
                result.put("receiptNo",UUID.fromString(body.path("receiptNo").asText()).toString());
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Lookup interrupted",e);
        } catch (IOException e) {
            throw new IllegalStateException("Lookup unavailable",e);
        }
    }

    @Override
    public String respond(String commandNo,String returnNo,String decision,String traceId) {
        for (String id : java.util.List.of(commandNo,returnNo,traceId))
            if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("Invalid identifier");
        if (!java.util.Set.of("SIGN","REJECT").contains(decision)) throw new IllegalArgumentException("Invalid decision");
        var uri=URI.create(endpoint+"/"+commandNo+"/returns/"+returnNo+"/"+decision);
        var request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(2))
                .header("X-Trace-Id",traceId).header("X-Demo-Token",token)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        try {
            var response=client.send(request,HttpResponse.BodyHandlers.ofString());
            log.info("traceId={} returnNo={} mockHttp={}",traceId,returnNo,response.statusCode());
            if (response.statusCode()!=200) throw new IllegalStateException("Unconfirmed return");
            var ack=json.readTree(response.body());
            if (!returnNo.equals(ack.path("returnNo").asText()) || !commandNo.equals(ack.path("commandNo").asText())
                    || !decision.equals(ack.path("decision").asText())) throw new IllegalStateException("Return mismatch");
            return decision;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Response interrupted",e);
        } catch (IOException e) {
            throw new IllegalStateException("Return channel unavailable",e);
        }
    }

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
