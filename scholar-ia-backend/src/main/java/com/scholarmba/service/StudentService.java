
package com.scholarmba.service;

import com.scholarmba.mock.MockData;
import com.scholarmba.model.Student;
import org.springframework.stereotype.Service;
import java.util.List;

@Service
public class StudentService {

    public List<Student> findAll() {
        return MockData.students();
    }
}
