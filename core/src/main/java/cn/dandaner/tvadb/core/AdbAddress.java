package cn.dandaner.tvadb.core;

/** 电视地址：host 或 host:port，默认端口 5555。 */
public final class AdbAddress {
    public static final int DEFAULT_PORT = 5555;

    public final String host;
    public final int port;

    public AdbAddress(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public static AdbAddress parse(String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("地址不能为空");
        String host = value;
        int port = DEFAULT_PORT;
        int colon = value.lastIndexOf(':');
        if (colon > 0 && colon < value.length() - 1) {
            host = value.substring(0, colon);
            try {
                port = Integer.parseInt(value.substring(colon + 1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("端口不是数字");
            }
            if (port <= 0 || port > 65535) throw new IllegalArgumentException("端口超出范围");
        }
        if (host.isEmpty() || !host.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("地址格式不对");
        }
        return new AdbAddress(host, port);
    }

    @Override
    public String toString() {
        return host + ":" + port;
    }
}
