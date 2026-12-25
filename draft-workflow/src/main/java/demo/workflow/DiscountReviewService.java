package demo.workflow;

import demo.api.DiscountReview;
import org.activiti.engine.ProcessEngine;
import org.apache.dubbo.config.annotation.DubboService;

@DubboService
public class DiscountReviewService extends ReviewEngine implements DiscountReview {
    public DiscountReviewService(ProcessEngine engine) {
        super(engine,"DISCOUNT","bankDiscount");
    }
}