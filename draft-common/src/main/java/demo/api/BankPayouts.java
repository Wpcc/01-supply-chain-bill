package demo.api;

import java.util.Map;

public interface BankPayouts {
    Map<String,String> lookup(long tenant,long enterprise,String application,String acceptance);
}