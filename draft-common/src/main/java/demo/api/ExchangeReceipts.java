package demo.api;

public interface ExchangeReceipts {
    String record(String commandNo, String acceptanceNo, String receiptNo, String ticket,
                  String amount, String outcome, String traceId);
}
