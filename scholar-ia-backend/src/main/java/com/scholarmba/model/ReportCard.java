
package com.scholarmba.model;

import java.util.List;

public class ReportCard {

    private String studentName;
    private String classroom;
    private Double average;
    private List<Grade> grades;
    private String generatedComment;

    public ReportCard() {}

    public ReportCard(String studentName, String classroom,
                      Double average, List<Grade> grades,
                      String generatedComment) {
        this.studentName = studentName;
        this.classroom = classroom;
        this.average = average;
        this.grades = grades;
        this.generatedComment = generatedComment;
    }

    public String getStudentName() { return studentName; }
    public String getClassroom() { return classroom; }
    public Double getAverage() { return average; }
    public List<Grade> getGrades() { return grades; }
    public String getGeneratedComment() { return generatedComment; }
}
