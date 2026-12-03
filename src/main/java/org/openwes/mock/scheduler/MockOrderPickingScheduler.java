package org.openwes.mock.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.openwes.mock.config.MockConfig;
import org.openwes.mock.constants.ApiCodeEnum;
import org.openwes.mock.constants.PutWallSlotStatusEnum;
import org.openwes.mock.constants.WorkStationStatusEnum;
import org.openwes.mock.dto.WorkStationDTO;
import org.openwes.mock.dto.WorkStationVO;
import org.openwes.mock.service.StationService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.ObjectUtils;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Component
@Slf4j
@RequiredArgsConstructor
public class MockOrderPickingScheduler {

    private final StationService stationService;
    private final MockConfig mockConfig;
    private final Executor workStationExecutor;

    @Scheduled(cron = "0/1 * * * * *")
    public void schedulePicking() {

        if (!mockConfig.isOpenMockPicking()) {
            return;
        }

        List<WorkStationDTO> workStations = stationService.getAllWorkStation();

        if (ObjectUtils.isEmpty(workStations)
                || workStations.stream().noneMatch(v -> v.getWorkStationStatus() != WorkStationStatusEnum.OFFLINE)) {
            return;
        }

        workStations.forEach(workStationDTO -> {

            CompletableFuture.runAsync(() -> {

                WorkStationVO workStation = stationService.getWorkStationVO(workStationDTO.getId());
                if (workStation == null) {
                    return;
                }

                boolean hasProcessingTasks = workStation.getSkuArea() != null
                        && !ObjectUtils.isEmpty(workStation.getSkuArea().getProcessingTasks());
                execute(workStation, hasProcessingTasks);
                if (hasProcessingContainers(workStation)) {
                    scanBarcode(workStation);
                }

            }, workStationExecutor).exceptionally(throwable -> {
                log.error("schedulePicking error", throwable);
                return null;
            });
        });

    }

    private void scanBarcode(WorkStationVO workStation) {
        String skuCode = getPickingSkuCode(workStation);
        if (ObjectUtils.isEmpty(skuCode)) {
            return;
        }
        stationService.execute(workStation.getWorkStationId(), ApiCodeEnum.SCAN_BARCODE, skuCode);
        sleep(new Random().nextInt(10, 50));
    }

    private boolean hasProcessingContainers(WorkStationVO workStation) {
        WorkStationVO.WorkLocationArea workLocationArea = workStation.getWorkLocationArea();
        return workLocationArea != null
                && !ObjectUtils.isEmpty(workLocationArea.getProcessingContainers());
    }

    private void execute(WorkStationVO workStation, boolean hasProcessingTasks) {
        if (workStation.getPutWallArea() == null) {
            return;
        }
        workStation.getPutWallArea().getPutWallViews()
                .forEach(putWallView -> {
                    putWallView.getPutWallSlots().forEach(putWallSlotDTO -> {

                        if (putWallSlotDTO.getPutWallSlotStatus() == PutWallSlotStatusEnum.WAITING_BINDING) {

                            //bind container
                            stationService.execute(workStation.getWorkStationId(), ApiCodeEnum.INPUT, putWallSlotDTO.getPutWallSlotCode());
                            stationService.execute(workStation.getWorkStationId(), ApiCodeEnum.INPUT, UUID.randomUUID());

                        } else if (putWallSlotDTO.getPutWallSlotStatus() == PutWallSlotStatusEnum.DISPATCH
                                && hasProcessingTasks) {
                            stationService.execute(workStation.getWorkStationId(), ApiCodeEnum.TAP_PUT_WALL_SLOT,
                                    Map.of("putWallSlotCode", putWallSlotDTO.getPutWallSlotCode()));
                        } else if (putWallSlotDTO.getPutWallSlotStatus() == PutWallSlotStatusEnum.WAITING_SEAL) {
                            stationService.execute(workStation.getWorkStationId(), ApiCodeEnum.TAP_PUT_WALL_SLOT,
                                    Map.of("putWallSlotCode", putWallSlotDTO.getPutWallSlotCode()));
                        }
                    });
                });
    }

    private void sleep(int sleepTimeMillis) {
        try {
            Thread.sleep(sleepTimeMillis);
        } catch (InterruptedException e) {
            log.error("sleep interrupt", e);
            Thread.currentThread().interrupt();
        }
    }

    private String getPickingSkuCode(WorkStationVO workStation) {
        WorkStationVO.SkuArea skuArea = workStation.getSkuArea();
        if (skuArea == null) {
            return "";
        }

        List<WorkStationVO.SkuArea.SkuTaskInfo> views = skuArea.getOperationViews();
        if (ObjectUtils.isEmpty(views)) {
            views = skuArea.getPickingViews();
        }
        if (ObjectUtils.isEmpty(views) || views.get(0).getSkuMainDataDTO() == null) {
            return "";
        }

        return views.get(0).getSkuMainDataDTO().getSkuCode();
    }

}
