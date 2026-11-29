package com.takeaway.aspect;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.takeaway.annotation.OperationLog;
import com.takeaway.common.context.CurrentUser;
import com.takeaway.common.context.UserContext;
import com.takeaway.entity.OperationRecord;
import com.takeaway.mapper.OperationRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 操作日志切面：记录管理端写操作的操作人、参数、耗时与结果。
 * <p>
 * 日志写入失败不影响业务（吞掉异常并打印错误日志）。
 */
@Aspect
@Component
@Order(3)
@RequiredArgsConstructor
@Slf4j
public class OperationLogAspect {

    /** 参数最大记录长度 */
    private static final int PARAM_MAX_LENGTH = 1000;

    /** 异常信息最大记录长度 */
    private static final int ERROR_MAX_LENGTH = 500;

    private final OperationRecordMapper operationRecordMapper;
    private final ObjectMapper objectMapper;

    @Around("@annotation(operationLog)")
    public Object around(ProceedingJoinPoint joinPoint, OperationLog operationLog) throws Throwable {
        long start = System.currentTimeMillis();
        boolean success = true;
        String errorMsg = null;
        try {
            return joinPoint.proceed();
        } catch (Throwable e) {
            success = false;
            errorMsg = e.getMessage();
            throw e;
        } finally {
            saveLog(joinPoint, operationLog, System.currentTimeMillis() - start, success, errorMsg);
        }
    }

    private void saveLog(ProceedingJoinPoint joinPoint, OperationLog operationLog,
                         long costTime, boolean success, String errorMsg) {
        try {
            OperationRecord record = new OperationRecord();
            record.setModule(operationLog.module());
            record.setDescription(operationLog.value());
            record.setMethod(joinPoint.getSignature().getDeclaringType().getSimpleName()
                    + "." + joinPoint.getSignature().getName());
            record.setParams(truncate(serializeArgs(joinPoint.getArgs()), PARAM_MAX_LENGTH));
            record.setCostTime(costTime);
            record.setSuccess(success ? 1 : 0);
            record.setErrorMsg(truncate(errorMsg, ERROR_MAX_LENGTH));

            CurrentUser user = UserContext.get();
            if (user != null) {
                record.setOperatorId(user.getId());
                record.setOperatorName(user.getUsername());
            }
            operationRecordMapper.insert(record);
        } catch (Exception e) {
            // 日志记录失败不能影响正常业务
            log.error("保存操作日志失败，method={}", joinPoint.getSignature().toShortString(), e);
        }
    }

    private String serializeArgs(Object[] args) {
        try {
            return objectMapper.writeValueAsString(args);
        } catch (Exception e) {
            return String.valueOf(args.length) + " 个参数（无法序列化）";
        }
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
