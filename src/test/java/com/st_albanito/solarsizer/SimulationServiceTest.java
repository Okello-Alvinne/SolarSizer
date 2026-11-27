package com.st_albanito.solarsizer;

import com.st_albanito.solarsizer.auth.User;
import com.st_albanito.solarsizer.catalog.*;
import com.st_albanito.solarsizer.irradiance.IrradianceTypicalDay;
import com.st_albanito.solarsizer.irradiance.IrradianceTypicalDayId;
import com.st_albanito.solarsizer.irradiance.IrradianceTypicalDayRepository;
import com.st_albanito.solarsizer.irradiance.Location;
import com.st_albanito.solarsizer.project.Project;
import com.st_albanito.solarsizer.project.ProjectRepository;
import com.st_albanito.solarsizer.simulation.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SimulationServiceTest {

    @Mock private ProjectRepository projectRepository;
    @Mock private SimulationRepository simulationRepository;
    @Mock private SimulationHourlyRepository simulationHourlyRepository;
    @Mock private IrradianceTypicalDayRepository irradianceRepository;
    @Mock private PanelRepository panelRepository;
    @Mock private BatteryRepository batteryRepository;
    @Mock private InverterRepository inverterRepository;

    @InjectMocks
    private SimulationService simulationService;

    private User testUser;
    private Location nairobi;
    private Panel testPanel;
    private Battery testBattery;
    private Inverter testInverter;

    @BeforeEach
    void setUp() {
        testUser = User.builder()
                .id(UUID.randomUUID())
                .email("engineer@solasizer.test")
                .build();

        nairobi = Location.builder()
                .id(1L)
                .name("Nairobi")
                .country("Kenya")
                .latitude(new BigDecimal("-1.29210"))
                .longitude(new BigDecimal("36.82190"))
                .timezone("Africa/Nairobi")
                .build();

        testPanel = Panel.builder()
                .id(1L)
                .brand("Jinko")
                .model("Tiger Neo 550W")
                .ratedWatts(new BigDecimal("550.0"))
                .tempCoeffPmax(new BigDecimal("-0.30"))
                .price(new BigDecimal("180.00"))
                .build();

        testBattery = Battery.builder()
                .id(1L)
                .brand("Pylontech")
                .model("US5000")
                .chemistry("LFP")
                .capacityKwh(new BigDecimal("4.80"))
                .nominalVoltage(new BigDecimal("48.0"))
                .usableDodPct(new BigDecimal("90.0"))
                .roundTripEffPct(new BigDecimal("95.0"))
                .price(new BigDecimal("1350.00"))
                .build();

        testInverter = Inverter.builder()
                .id(1L)
                .brand("Victron")
                .model("MultiPlus-II 5000")
                .type("OFF_GRID")
                .continuousW(5000)
                .surgeW(9000)
                .batteryVoltage(new BigDecimal("48.0"))
                .efficiencyPct(new BigDecimal("95.0"))
                .price(new BigDecimal("1400.00"))
                .build();
    }

    @Test
    void runSimulation_offGrid_sizesBatteryAndSaves288HourlySteps() {
        UUID projectId = UUID.randomUUID();
        Project project = Project.builder()
                .id(projectId)
                .user(testUser)
                .name("Off-Grid Test")
                .systemMode("OFF_GRID")
                .location(nairobi)
                .loadInputMethod("MANUAL")
                .manualDailyKwh(new BigDecimal("10.00"))
                .autonomyDays(new BigDecimal("1.5"))
                .tariffPerKwh(new BigDecimal("0.210"))
                .feedInPerKwh(BigDecimal.ZERO)
                .panel(testPanel)
                .battery(testBattery)
                .systemLossesPct(new BigDecimal("14.0"))
                .build();

        when(projectRepository.findByIdAndUserId(projectId, testUser.getId())).thenReturn(Optional.of(project));
        when(irradianceRepository.findByIdLocationIdOrderByIdMonthAscIdHourAsc(1L)).thenReturn(buildMock288Irradiance());
        when(inverterRepository.findByType("OFF_GRID")).thenReturn(List.of(testInverter));
        when(simulationRepository.save(any(Simulation.class))).thenAnswer(inv -> {
            Simulation s = inv.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID());
            return s;
        });

        SimulationResponse response = simulationService.runSimulation(
                testUser, projectId, new RunSimulationRequest("Unit Test Off-Grid", null)
        );

        assertEquals("COMPLETED", response.status());
        assertTrue(response.panelCount() >= 4, "Should size at least 4 panels for 10 kWh/day");
        assertEquals(4, response.batteryCount(), "10 kWh * 1.5 days / (4.8 * 0.90 * 0.95) = 3.65 -> 4 batteries");
        assertEquals(0.0, response.gridImportKwh().doubleValue(), "Off-grid mode must never import from grid");
        assertEquals(0.0, response.gridExportKwh().doubleValue(), "Off-grid mode must never export to grid");
        assertTrue(response.capex().doubleValue() > 0);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SimulationHourly>> hourlyCaptor = ArgumentCaptor.forClass(List.class);
        verify(simulationHourlyRepository).saveAll(hourlyCaptor.capture());
        assertEquals(288, hourlyCaptor.getValue().size(), "Must persist exactly 288 hourly records");
    }

    @Test
    void runSimulation_onGrid_sizesZeroBatteries() {
        UUID projectId = UUID.randomUUID();
        Project project = Project.builder()
                .id(projectId)
                .user(testUser)
                .name("On-Grid Test")
                .systemMode("ON_GRID")
                .location(nairobi)
                .loadInputMethod("MANUAL")
                .manualDailyKwh(new BigDecimal("15.00"))
                .tariffPerKwh(new BigDecimal("0.220"))
                .feedInPerKwh(new BigDecimal("0.080"))
                .panel(testPanel)
                .systemLossesPct(new BigDecimal("14.0"))
                .build();

        when(projectRepository.findByIdAndUserId(projectId, testUser.getId())).thenReturn(Optional.of(project));
        when(irradianceRepository.findByIdLocationIdOrderByIdMonthAscIdHourAsc(1L)).thenReturn(buildMock288Irradiance());
        when(inverterRepository.findByType("ON_GRID")).thenReturn(List.of(testInverter));
        when(simulationRepository.save(any(Simulation.class))).thenAnswer(inv -> {
            Simulation s = inv.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID());
            return s;
        });

        SimulationResponse response = simulationService.runSimulation(testUser, projectId, null);

        assertEquals(0, response.batteryCount());
        assertEquals(BigDecimal.ZERO.setScale(2), response.batteryKwh());
        assertTrue(response.gridImportKwh().doubleValue() > 0, "On-grid imports at night when PV = 0");
        assertTrue(response.gridExportKwh().doubleValue() > 0, "On-grid exports midday surplus");
    }

    @Test
    void runSimulation_zeroDailyLoad_throwsBadRequest() {
        UUID projectId = UUID.randomUUID();
        Project emptyProject = Project.builder()
                .id(projectId)
                .user(testUser)
                .name("Empty Load Project")
                .systemMode("HYBRID")
                .location(nairobi)
                .loadInputMethod("DEVICES")
                .tariffPerKwh(new BigDecimal("0.210"))
                .build();

        when(projectRepository.findByIdAndUserId(projectId, testUser.getId())).thenReturn(Optional.of(emptyProject));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> simulationService.runSimulation(testUser, projectId, null)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    private List<IrradianceTypicalDay> buildMock288Irradiance() {
        List<IrradianceTypicalDay> rows = new ArrayList<>(288);
        for (short m = 1; m <= 12; m++) {
            for (short h = 0; h < 24; h++) {
                // Simple daytime bell curve giving ~5.5 PSH/day
                double ghi = (h >= 7 && h <= 16) ? 550.0 : 0.0;
                rows.add(IrradianceTypicalDay.builder()
                        .id(new IrradianceTypicalDayId(1L, m, h))
                        .location(nairobi)
                        .ghiWM2(BigDecimal.valueOf(ghi))
                        .tempC(new BigDecimal("24.0"))
                        .build());
            }
        }
        return rows;
    }
}