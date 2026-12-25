package demo.api;

import java.util.Map;

public interface TradeDocuments {
    Map<String,String> list(long tenant,long enterprise,String application);
    String put(long tenant,long enterprise,String application,String kind,String filename,byte[] content);
    byte[] read(long tenant,long enterprise,String application,String kind);
    String freeze(long tenant,long enterprise,String application,String contractHash,String invoiceHash);
}