package com.rte.server.amf;

/** One message body: target, response URI, data (value model). */
public class AmfBody {
    public String target;
    public String response;
    public Object data;

    public AmfBody() {}

    public AmfBody(String target, String response, Object data) {
        this.target = target;
        this.response = response;
        this.data = data;
    }
}
