package demo.business;

// Development identities only. Production must derive this from authenticated claims.
record Owner(long tenant, long enterprise) {
    static Owner of(String user) {
        return switch (user) {
            case "alice" -> new Owner(1, 101);
            case "bob" -> new Owner(2, 101);
            case "carol" -> new Owner(1, 102);
            case "trust-demo" -> new Owner(901, 90101);
            default -> null;
        };
    }
}