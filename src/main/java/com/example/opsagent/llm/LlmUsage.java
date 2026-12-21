package com.example.opsagent.llm;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * token 用量。别小看这三个数字 ——
 * 它是你后面算成本、做预算控制、写"成本下降 xx%"的唯一数据来源。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LlmUsage {
    private int promptTokens;
    private int completionTokens;
    private int totalTokens;
}
