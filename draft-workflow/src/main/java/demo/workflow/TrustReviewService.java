package demo.workflow;

import demo.api.TrustReview;
import org.activiti.engine.ProcessEngine;
import org.apache.dubbo.config.annotation.DubboService;

@DubboService
public class TrustReviewService extends ReviewEngine implements TrustReview {
    public TrustReviewService(ProcessEngine engine) {
        super(engine,"TRUST","trustTransfer");
    }
}