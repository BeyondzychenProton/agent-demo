package com.beyondzy.demo.service.knowledge;

import com.beyondzy.demo.domain.knowledge.KnowledgeBaseBean;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.Dataset;
import java.util.Collection;
import java.util.List;

/** 管理服务先核验管理员身份，调用本服务完成来源读取后再开启配置写事务。 */
public interface KnowledgeSourceService {
    List<Dataset> page(String keyword, int page, int size);
    List<Dataset> verifySelection(Collection<String> datasetIds);
    List<KnowledgeBaseBean> refresh(Collection<Long> ids);
}
