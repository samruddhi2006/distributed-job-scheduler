package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Value;

@Builder
@Value
public class ExecutionTrendBucketResponse {
  public String key;
  public long ok;
  public long bad;
  public long warn;
}