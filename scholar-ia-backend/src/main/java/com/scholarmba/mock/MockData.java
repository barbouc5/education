
package com.scholarmba.mock;

import com.scholarmba.model.Student;
import java.util.List;

public class MockData {

    public static List<Student> students() {
        return List.of(
            new Student(1L, "Barbouca", "Adam", 18.5, "3A"),
            new Student(2L, "Barboucha", "Nour", 12.5, "3A"),
            new Student(3L, "Barboucha", "Mohamed", 9.2, "2B")
        );
    }
}
