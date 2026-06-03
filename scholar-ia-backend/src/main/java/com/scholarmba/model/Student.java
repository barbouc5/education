
package com.scholarmba.model;

public class Student {

    private Long id;
    private String firstName;
    private String lastName;
    private Double average;
    private String classroom;

    public Student() {}

    public Student(Long id, String firstName, String lastName, Double average, String classroom) {
        this.id = id;
        this.firstName = firstName;
        this.lastName = lastName;
        this.average = average;
        this.classroom = classroom;
    }

    public Long getId() { return id; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public Double getAverage() { return average; }
    public String getClassroom() { return classroom; }
}
