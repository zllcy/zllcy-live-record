package com.zllcy.liverecord.web.api;

import com.zllcy.liverecord.service.TaskService;
import com.zllcy.liverecord.web.api.dto.TaskCreateRequest;
import com.zllcy.liverecord.web.api.dto.TaskUpdateRequest;
import com.zllcy.liverecord.web.api.dto.TaskView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/tasks")
public class TaskApiController {

    private final TaskService taskService;

    public TaskApiController(TaskService taskService) {
        this.taskService = taskService;
    }

    @GetMapping
    public List<TaskView> list() {
        return taskService.listTasks();
    }

    @PostMapping
    public ResponseEntity<TaskView> create(@Valid @RequestBody TaskCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(taskService.createTask(request));
    }

    @PutMapping("/{id}")
    public TaskView update(@PathVariable long id, @Valid @RequestBody TaskUpdateRequest request) {
        return taskService.updateTask(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        taskService.deleteTask(id);
    }

    @PostMapping("/{id}/check")
    public TaskView check(@PathVariable long id) {
        return taskService.checkTask(id);
    }

    @PostMapping("/{id}/record")
    public TaskView record(@PathVariable long id) {
        return taskService.startRecording(id);
    }

    @PostMapping("/{id}/stop")
    public TaskView stop(@PathVariable long id) {
        return taskService.stopRecording(id);
    }
}
