package com.xiaolin.domain.sync.service.version;

import com.xiaolin.domain.sync.adapter.repository.ISyncVersionRepository;
import com.xiaolin.domain.sync.model.valobj.DataVersion;
import com.xiaolin.domain.sync.service.ISyncVersionService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 数据版本服务实现
 *
 * @author xiaolin
 */
@Service
public class SyncVersionService implements ISyncVersionService {

    @Resource
    private ISyncVersionRepository syncVersionRepository;

    @Override
    public DataVersion queryVersion(String userId) {
        Map<String, String> sections = new LinkedHashMap<>(syncVersionRepository.querySections(userId));
        return DataVersion.builder()
                .sections(sections)
                .revision(digest(new LinkedHashMap<>(sections).toString()))
                .build();
    }

    private String digest(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

}
