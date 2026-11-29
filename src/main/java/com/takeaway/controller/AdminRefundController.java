package com.takeaway.controller;

import com.takeaway.annotation.OperationLog;
import com.takeaway.common.result.Result;
import com.takeaway.service.RefundService;
import com.takeaway.vo.PageResult;
import com.takeaway.vo.RefundVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 退款审核（管理端）
 */
@RestController
@RequestMapping("/api/admin/refund")
@RequiredArgsConstructor
public class AdminRefundController {

    private final RefundService refundService;

    /** 退款记录分页 */
    @GetMapping("/page")
    public Result<PageResult<RefundVO>> pageQuery(@RequestParam(defaultValue = "1") Integer page,
                                                  @RequestParam(defaultValue = "10") Integer pageSize,
                                                  @RequestParam(required = false) Integer status) {
        return Result.success(refundService.pageQuery(page, pageSize, status));
    }

    /** 同意退款 */
    @OperationLog(module = "退款管理", value = "同意退款")
    @PutMapping("/{id}/agree")
    public Result<Void> agree(@PathVariable Long id,
                              @RequestParam(required = false) String remark) {
        refundService.agree(id, remark);
        return Result.success();
    }

    /** 拒绝退款 */
    @OperationLog(module = "退款管理", value = "拒绝退款")
    @PutMapping("/{id}/reject")
    public Result<Void> reject(@PathVariable Long id,
                               @RequestParam(required = false) String remark) {
        refundService.reject(id, remark);
        return Result.success();
    }
}
