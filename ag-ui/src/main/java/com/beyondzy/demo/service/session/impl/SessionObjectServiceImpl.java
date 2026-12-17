package com.beyondzy.demo.service.session.impl;

import com.beyondzy.demo.domain.session.SessionObjectBean;
import com.beyondzy.demo.mapper.session.SessionObjectMapper;
import com.beyondzy.demo.service.session.SessionObjectService;
import com.beyondzy.demo.support.DbTimes;
import io.agentscope.core.session.AtomicSessionStorage;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** 会话对象服务实现：通过 Mapper 维持跨实例的版本比较并交换语义。 */
@Service
public class SessionObjectServiceImpl implements SessionObjectService {
    private final SessionObjectMapper mapper;

    public SessionObjectServiceImpl(SessionObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public AtomicSessionStorage.Value read(long userId, String objectPath) {
        SessionObjectBean object = mapper.findObject(userId, objectPath);
        return object == null ? null : new AtomicSessionStorage.Value(object.getVersion(), object.getPayload());
    }

    @Override
    public Map<String, byte[]> readPayloads(long userId, List<String> paths) {
        if (paths.isEmpty()) return Map.of();
        Map<String, byte[]> result = new HashMap<>();
        for (var row : mapper.findObjects(userId, paths)) result.put(row.getObjectPath(), row.getPayload());
        return result;
    }

    @Override
    public boolean compareAndSet(long userId, String objectPath, long expectedVersion, byte[] payload) {
        LocalDateTime now = DbTimes.now();
        if (expectedVersion == 0) {
            try {
                return mapper.insertFirstVersion(userId, objectPath, payload, now) == 1;
            } catch (DuplicateKeyException conflict) {
                // 另一实例已创建该对象，首版本写入失败即代表 CAS 冲突。
                return false;
            }
        }
        return mapper.updateIfVersionMatches(userId, objectPath, expectedVersion, payload, now) == 1;
    }
}
