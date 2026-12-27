package com.rte.server.amf;

public class AmfHeader {
    public String name;
    public boolean required;
    public Object data;

    public AmfHeader() {}

    public AmfHeader(String name, boolean required, Object data) {
        this.name = name;
        this.required = required;
        this.data = data;
    }
}
