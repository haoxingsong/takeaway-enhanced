package com.takeaway.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.takeaway.common.constant.OrderConstant;
import com.takeaway.common.context.CurrentUser;
import com.takeaway.common.context.UserContext;
import com.takeaway.common.exception.BaseException;
import com.takeaway.common.result.ResultCode;
import com.takeaway.dto.RefundApplyDTO;
import com.takeaway.entity.Orders;
import com.takeaway.entity.RefundRecord;
import com.takeaway.mapper.OrdersMapper;
import com.takeaway.mapper.RefundRecordMapper;
import com.takeaway.service.OrderService;
import com.takeaway.service.RefundService;
import com.takeaway.vo.PageResult;
import com.takeaway.vo.RefundVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 退款服务实现
 */
@Service
@RequiredArgsConstructor
public class RefundServiceImpl implements RefundService {

    /** 退款状态：申请中 */
    private static final Integer REFUND_PENDING = 1;

    /** 退款状态：已退款 */
    private static final Integer REFUNDED = 2;

    /** 退款状态：已拒绝 */
    private static final Integer REFUND_REJECTED = 3;

    private final RefundRecordMapper refundRecordMapper;
    private final OrdersMapper ordersMapper;
    private final OrderService orderService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void apply(RefundApplyDTO dto) {
        Long userId = currentUserId();
        Orders orders = ordersMapper.selectById(dto.getOrderId());
        if (orders == null) {
            throw new BaseException(ResultCode.NOT_FOUND);
        }
        if (!userId.equals(orders.getUserId())) {
            throw new BaseException(ResultCode.FORBIDDEN);
        }
        if (!OrderConstant.PAID.equals(orders.getPayStatus())) {
            throw new BaseException("订单未支付，无需退款");
        }
        if (!OrderConstant.TO_BE_CONFIRMED.equals(orders.getStatus())) {
            throw new BaseException("当前订单状态不支持退款");
        }
        Long pendingCount = refundRecordMapper.selectCount(new LambdaQueryWrapper<RefundRecord>()
                .eq(RefundRecord::getOrderId, orders.getId())
                .eq(RefundRecord::getStatus, REFUND_PENDING));
        if (pendingCount != null && pendingCount > 0) {
            throw new BaseException("该订单已提交退款申请，请勿重复提交");
        }

        RefundRecord record = new RefundRecord();
        record.setOrderId(orders.getId());
        record.setOrderNumber(orders.getNumber());
        record.setAmount(orders.getAmount());
        record.setReason(dto.getReason());
        record.setStatus(REFUND_PENDING);
        refundRecordMapper.insert(record);

        // 订单进入退款中，暂停后续流转
        Orders update = new Orders();
        update.setId(orders.getId());
        update.setStatus(OrderConstant.REFUNDING);
        ordersMapper.updateById(update);
    }

    @Override
    public PageResult<RefundVO> pageQuery(Integer page, Integer pageSize, Integer status) {
        Page<RefundRecord> pageParam = new Page<>(page == null ? 1 : page, pageSize == null ? 10 : pageSize);
        refundRecordMapper.selectPage(pageParam, new LambdaQueryWrapper<RefundRecord>()
                .eq(status != null, RefundRecord::getStatus, status)
                .orderByDesc(RefundRecord::getCreateTime));
        List<RefundVO> records = pageParam.getRecords().stream()
                .map(record -> {
                    RefundVO vo = new RefundVO();
                    BeanUtils.copyProperties(record, vo);
                    return vo;
                })
                .collect(Collectors.toList());
        return new PageResult<>(pageParam.getTotal(), records);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void agree(Long id, String remark) {
        RefundRecord record = getPending(id);
        // 取消订单：状态改为已取消、支付状态改为已退款、归还库存
        orderService.cancelForRefund(record.getOrderId(),
                "退款通过" + (StringUtils.hasText(record.getReason()) ? "：" + record.getReason() : ""));
        updateRefundStatus(record.getId(), REFUNDED, remark);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reject(Long id, String remark) {
        RefundRecord record = getPending(id);
        Orders orders = ordersMapper.selectById(record.getOrderId());
        if (orders != null && OrderConstant.REFUNDING.equals(orders.getStatus())) {
            // 拒绝退款后订单恢复为待接单
            Orders update = new Orders();
            update.setId(orders.getId());
            update.setStatus(OrderConstant.TO_BE_CONFIRMED);
            ordersMapper.updateById(update);
        }
        updateRefundStatus(record.getId(), REFUND_REJECTED, remark);
    }

    private RefundRecord getPending(Long id) {
        RefundRecord record = refundRecordMapper.selectById(id);
        if (record == null) {
            throw new BaseException(ResultCode.NOT_FOUND);
        }
        if (!REFUND_PENDING.equals(record.getStatus())) {
            throw new BaseException("该退款申请已处理，无法重复审核");
        }
        return record;
    }

    private void updateRefundStatus(Long id, Integer status, String remark) {
        RefundRecord update = new RefundRecord();
        update.setId(id);
        update.setStatus(status);
        update.setAuditRemark(remark);
        update.setAuditTime(LocalDateTime.now());
        refundRecordMapper.updateById(update);
    }

    private Long currentUserId() {
        CurrentUser user = UserContext.get();
        if (user == null) {
            throw new BaseException(ResultCode.UNAUTHORIZED);
        }
        return user.getId();
    }
}
