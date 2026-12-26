package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.FailureCategory;
import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class FailureCategoryCount {
    FailureCategory category;
    long count;
}
