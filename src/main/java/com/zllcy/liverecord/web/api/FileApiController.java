package com.zllcy.liverecord.web.api;

import com.zllcy.liverecord.service.RecordFileService;
import com.zllcy.liverecord.web.api.dto.BatchDeleteRequest;
import com.zllcy.liverecord.web.api.dto.BatchDeleteResult;
import com.zllcy.liverecord.web.api.dto.FileView;
import com.zllcy.liverecord.web.api.dto.PreviewView;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/files")
public class FileApiController {

    private final RecordFileService recordFileService;

    public FileApiController(RecordFileService recordFileService) {
        this.recordFileService = recordFileService;
    }

    @GetMapping
    public List<FileView> list(@RequestParam(required = false) Long taskId) {
        return recordFileService.listFiles(taskId);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        recordFileService.deleteFile(id);
    }

    @PostMapping("/batch-delete")
    public BatchDeleteResult batchDelete(@Valid @RequestBody BatchDeleteRequest request) {
        return recordFileService.deleteFiles(request.ids());
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable long id) {
        return recordFileService.download(id);
    }

    @PostMapping("/{id}/preview")
    public PreviewView preparePreview(@PathVariable long id) {
        return recordFileService.preparePreview(id);
    }

    @GetMapping("/{id}/preview/content")
    public ResponseEntity<ResourceRegion> previewContent(@PathVariable long id,
                                                         @RequestHeader(value = HttpHeaders.RANGE, required = false)
                                                         String rangeHeader) {
        return recordFileService.previewContent(id, rangeHeader);
    }
}
