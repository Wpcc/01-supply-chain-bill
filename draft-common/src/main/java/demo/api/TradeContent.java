package demo.api;

import java.security.*;
import java.util.*;

public final class TradeContent {
    private TradeContent() {}

    public static String digest(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch(NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean valid(String name,byte[] data) {
        if(name==null || name.length()>120 || !name.matches("[\\p{L}\\p{N}_ .-]+\\.(?i:pdf|png|jpg|jpeg)")
            || data==null || data.length<10 || data.length>1048576) return false;
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        String head=HexFormat.of().formatHex(data,0,8);
        return switch(ext) {
            case "pdf" -> head.startsWith("255044462d");
            case "png" -> head.equals("89504e470d0a1a0a");
            default -> head.startsWith("ffd8ff");
        };
    }
}