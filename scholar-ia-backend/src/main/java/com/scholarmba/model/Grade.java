
package com.scholarmba.model;

public class Grade {

    private String subject;
    private Double value;

    public Grade() {}

    public Grade(String subject, Double value) {
        this.subject = subject;
        this.value = value;
    }

    public String getSubject() { return subject; }
    public Double getValue() { return value; }
}
