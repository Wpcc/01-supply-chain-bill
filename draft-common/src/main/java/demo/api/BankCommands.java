package demo.api;

import java.util.Map;

public interface BankCommands {
    String agreement(long tenant,long enterprise,String bank,boolean sign);
    Map<String,String> receipts(long tenant,long enterprise,String bank,String application,boolean send);
}