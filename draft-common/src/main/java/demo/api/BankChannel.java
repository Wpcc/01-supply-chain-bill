package demo.api;

// The local bank simulator stores receipts only. Null means no receipt yet.
public interface BankChannel {
    String agreement(long tenant,long enterprise,String bank,boolean sign);
    String receipt(long tenant,long enterprise,String bank,String application,String kind);
    String upload(long tenant,long enterprise,String bank,String application,String kind,String hash,byte[] content);
}