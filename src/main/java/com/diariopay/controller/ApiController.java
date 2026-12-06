package com.diariopay.controller;

import com.diariopay.model.Loan;
import com.diariopay.model.Payment;
import com.diariopay.repository.LoanRepository;
import com.diariopay.repository.PaymentRepository;
import com.diariopay.service.LoanStatusService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

// ─── Payments ────────────────────────────────────────────────────────────────
@RestController
@RequestMapping("/api/payments")
class PaymentController {

    @Autowired private PaymentRepository paymentRepo;
    @Autowired private LoanRepository    loanRepo;
    @Autowired private LoanStatusService loanStatusService;

    @PostMapping
    public ResponseEntity<?> addPayment(@RequestBody Map<String, Object> body, HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");

        String loanId = toString(body.get("loanId"));
        Optional<Loan> opt = loanRepo.findById(loanId);
        if (opt.isEmpty() || !opt.get().getUserId().equals(uid))
            return ResponseEntity.status(404).body("Loan not found");

        Loan loan = opt.get();
        Payment p = new Payment();
        p.setUserId(uid);
        p.setLoanId(loan.getId());
        p.setAmount(toDouble(body.get("amount")));
        p.setNote((String) body.getOrDefault("note", ""));
        p.setPaymentType((String) body.getOrDefault("paymentType", "normal"));
        // Fecha del pago: si el front envía "date" (yyyy-MM-dd) usamos esa fecha
        // (con la hora actual, para no perder el orden cronológico dentro del
        // mismo día); si no la envía, o llega inválida, usamos el momento actual.
        p.setDate(resolvePaymentDate(body.get("date")));

        // Préstamo "metodo": la cuota se cuenta por registros de tipo "capital"
        // (la web registra interés + capital por separado). Si el cliente móvil
        // manda la cuota completa como "normal", la dividimos aquí para que la
        // barra de progreso, las cuotas pagadas y la próxima fecha avancen.
        if (esCuotaMetodoSinDividir(loan, p)) {
            List<Payment> previos = paymentRepo.findByLoanIdAndArchivadoFalse(loan.getId());
            for (Payment parte : dividirCuotaMetodo(loan, p, previos)) paymentRepo.save(parte);
        } else {
            paymentRepo.save(p);
        }

        // Recalculamos el estado real del préstamo (active | overdue | paid)
        // en base a las cuotas que ya quedaron pagadas, no solo si ya se
        // terminó de pagar. Así, si el cliente se pone al día, el préstamo
        // sale de mora automáticamente en vez de quedarse "overdue" para siempre.
        List<Payment> payments = paymentRepo.findByLoanIdAndArchivadoFalse(loanId);
        String nuevoEstado = loanStatusService.calcularEstadoActual(loan, payments);
        if (!nuevoEstado.equals(loan.getStatus())) {
            loan.setStatus(nuevoEstado);
            if ("active".equals(nuevoEstado)) {
                loan.setMoraNotificada(false);
            }
            loanRepo.save(loan);
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /**
     * Guarda el orden manual del historial de pagos de un préstamo.
     * Body esperado: { "loanId": "...", "order": ["idPago1", "idPago2", ...] }
     * El array "order" debe venir en el orden en que se quieren ver los pagos
     * (el primero de la lista queda arriba del todo en el historial).
     */
    @PutMapping("/reorder")
    public ResponseEntity<?> reorderPayments(@RequestBody Map<String, Object> body, HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");

        String loanId = toString(body.get("loanId"));
        if (loanId == null) return ResponseEntity.badRequest().body("loanId es requerido");

        Optional<Loan> opt = loanRepo.findById(loanId);
        if (opt.isEmpty() || !opt.get().getUserId().equals(uid))
            return ResponseEntity.status(404).body("Loan not found");

        Object rawOrder = body.get("order");
        if (!(rawOrder instanceof List<?> orderList))
            return ResponseEntity.badRequest().body("order debe ser una lista de IDs de pagos");

        int index = 0;
        for (Object idObj : orderList) {
            String paymentId = toString(idObj);
            if (paymentId == null) { index++; continue; }
            Optional<Payment> pOpt = paymentRepo.findById(paymentId);
            if (pOpt.isPresent()
                    && loanId.equals(pOpt.get().getLoanId())
                    && uid.equals(pOpt.get().getUserId())) {
                Payment p = pOpt.get();
                p.setSortOrder(index);
                paymentRepo.save(p);
            }
            index++;
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }


    // Reparación (idempotente): pagos de préstamos "metodo" guardados como una sola
    // cuota "normal" se convierten en interés + capital. Cada préstamo se repara por
    // separado: si uno falla, los demás siguen.
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void repararAlArrancar() {
        try {
            int n = repararPrestamos(loanRepo.findAll());
            System.out.println("[PrestaApp] Reparación de cuotas método: " + n + " pagos reparados");
        } catch (Exception e) {
            System.err.println("[PrestaApp] Reparación de cuotas método falló: " + e);
        }
    }

    // Disparo manual: repara los préstamos del usuario con sesión iniciada.
    @PostMapping("/reparar-metodo")
    public ResponseEntity<?> repararManual(HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");
        List<Loan> propios = new ArrayList<>();
        for (Loan l : loanRepo.findAll()) if (uid.equals(l.getUserId())) propios.add(l);
        return ResponseEntity.ok(Map.of("reparados", repararPrestamos(propios)));
    }

    private int repararPrestamos(List<Loan> loans) {
        int total = 0;
        for (Loan loan : loans) {
            try {
                if (!"metodo".equals(loan.getLoanType())) continue;
                List<Payment> todos = new ArrayList<>(paymentRepo.findByLoanIdAndArchivadoFalse(loan.getId()));
                todos.sort(Comparator.comparing(Payment::getDate, Comparator.nullsFirst(Comparator.naturalOrder())));
                List<Payment> aReparar = new ArrayList<>();
                for (Payment x : todos) if (esCuotaMetodoSinDividir(loan, x)) aReparar.add(x);
                if (aReparar.isEmpty()) continue;
                List<Payment> acumulado = new ArrayList<>(todos);
                acumulado.removeAll(aReparar);
                for (Payment orig : aReparar) {
                    List<Payment> partes = dividirCuotaMetodo(loan, orig, acumulado);
                    for (Payment parte : partes) { paymentRepo.save(parte); acumulado.add(parte); }
                    paymentRepo.delete(orig);
                    total++;
                }
                String nuevo = loanStatusService.calcularEstadoActual(loan, paymentRepo.findByLoanIdAndArchivadoFalse(loan.getId()));
                if (!nuevo.equals(loan.getStatus())) { loan.setStatus(nuevo); loanRepo.save(loan); }
            } catch (Exception e) {
                System.err.println("[PrestaApp] No se pudo reparar el préstamo " + loan.getId() + ": " + e);
            }
        }
        return total;
    }

    // ─── Método: dividir una cuota "normal" en interés + capital ──────────────
    private boolean esCuotaMetodoSinDividir(Loan loan, Payment p) {
        return "metodo".equals(loan.getLoanType())
                && "normal".equals(p.getPaymentType())
                && p.getAmount() > 0;
    }

    private List<Payment> dividirCuotaMetodo(Loan loan, Payment original, List<Payment> previos) {
        int meses = loan.getMonths() > 0 ? loan.getMonths()
                : (loan.getTotalInstallments() > 0 ? loan.getTotalInstallments() : 1);
        int cobrosPorMes = "weekly".equals(loan.getFrequency()) ? 4
                : "biweekly".equals(loan.getFrequency()) ? 2 : 1;
        double r = loan.getInterest() / 100.0;
        double P = loan.getAmount();

        long positivos = previos.stream()
                .filter(x -> ("capital".equals(x.getPaymentType()) || "normal".equals(x.getPaymentType()))
                        && x.getAmount() > 0).count();
        long devoluciones = previos.stream().filter(x -> x.getAmount() < 0).count();
        int cobrosPagados = (int) Math.max(positivos - devoluciones, 0);
        int mesesCompletados = cobrosPagados / cobrosPorMes;

        double cuotaMensual = (r == 0) ? P / meses : P * r / (1 - Math.pow(1 + r, -meses));
        double saldo = P;
        for (int i = 0; i < mesesCompletados; i++) {
            saldo = Math.max(saldo - (cuotaMensual - saldo * r), 0);
        }
        double intActual = (saldo * r) / cobrosPorMes;

        double monto = original.getAmount();
        double abonoInt = Math.min(monto, intActual);
        double abonoCap = Math.max(monto - intActual, 0);

        List<Payment> partes = new ArrayList<>();
        String nota = original.getNote() == null ? "" : original.getNote();
        int numCuota = cobrosPagados + 1;
        if (abonoInt > 0) {
            partes.add(copiarPago(original, abonoInt, "interest", nota.isEmpty() ? "Intereses cuota " + numCuota : nota));
        }
        if (abonoCap > 0) {
            partes.add(copiarPago(original, abonoCap, "capital", nota.isEmpty() ? "Capital cuota " + numCuota : nota));
        }
        if (partes.isEmpty()) partes.add(original);
        return partes;
    }

    private Payment copiarPago(Payment o, double monto, String tipo, String nota) {
        Payment n = new Payment();
        n.setUserId(o.getUserId());
        n.setLoanId(o.getLoanId());
        n.setAmount(monto);
        n.setPaymentType(tipo);
        n.setNote(nota);
        n.setDate(o.getDate());
        return n;
    }

    private double toDouble(Object v) {
        if (v == null) return 0;
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(v.toString()); } catch (Exception e) { return 0; }
    }

    private String toString(Object v) {
        return v == null ? null : v.toString();
    }

    /**
     * Convierte la fecha elegida por el usuario (String "yyyy-MM-dd") en un
     * LocalDateTime. Se conserva la hora actual para que, si se registran
     * varios pagos el mismo día, mantengan su orden real de creación.
     * Si no llega fecha, o llega en un formato inválido, se usa "ahora".
     */
    private LocalDateTime resolvePaymentDate(Object rawDate) {
        if (rawDate == null) return LocalDateTime.now();
        String value = rawDate.toString().trim();
        if (value.isEmpty()) return LocalDateTime.now();
        try {
            LocalDate fecha = LocalDate.parse(value); // espera "yyyy-MM-dd"
            return fecha.atTime(LocalTime.now());
        } catch (Exception e) {
            return LocalDateTime.now();
        }
    }
}

// ─── Stats ───────────────────────────────────────────────────────────────────
@RestController
@RequestMapping("/api/stats")
class StatsController {

    @Autowired private LoanRepository    loanRepo;
    @Autowired private PaymentRepository paymentRepo;

    @GetMapping
    public ResponseEntity<?> getStats(HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");

        LocalDateTime todayStart = LocalDateTime.now().toLocalDate().atStartOfDay();
        List<Loan>    activeLoans = loanRepo.findByUserIdAndStatus(uid, "active");
        List<Payment> allPayments = paymentRepo.findByUserId(uid).stream()
                .filter(p -> !p.isArchivado())
                .toList();

        double totalLoaned    = activeLoans.stream().mapToDouble(Loan::getAmount).sum();
        double totalCollected = allPayments.stream().mapToDouble(Payment::getAmount).sum();
        double pending        = Math.max(totalLoaned - totalCollected, 0);
        long completed = loanRepo.countByUserIdAndStatus(uid, "paid");
        long overdue   = loanRepo.countByUserIdAndStatus(uid, "overdue");

        List<Payment> todayPay = allPayments.stream()
                .filter(p -> p.getDate() != null && p.getDate().isAfter(todayStart))
                .toList();
        double todayCollected = todayPay.stream().mapToDouble(Payment::getAmount).sum();

        List<Map<String, Object>> chart = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            LocalDateTime dayStart = todayStart.minusDays(i);
            LocalDateTime dayEnd   = dayStart.plusDays(1);
            double val = allPayments.stream()
                    .filter(p -> p.getDate() != null
                            && !p.getDate().isBefore(dayStart)
                            && p.getDate().isBefore(dayEnd))
                    .mapToDouble(Payment::getAmount).sum();
            chart.add(Map.of("label", dayLabel(dayStart, i), "value", val));
        }

        // ─── Total de plata (capital + interés) que falta por cobrar en TODOS
        // los préstamos activos/en mora, y total de interés que se gana este
        // mes en curso. Se recalculan en vivo en cada carga con los pagos
        // registrados hasta el momento, así que bajan solos cuando pagan y
        // el interés del mes "se renueva" automáticamente al cambiar de mes.
        List<Loan> loansNoPagados = loanRepo.findByUserId(uid).stream()
                .filter(l -> !"paid".equals(l.getStatus()))
                .toList();

        double saldoTotalConInteres = 0;
        double interesMesActual     = 0;
        for (Loan loan : loansNoPagados) {
            List<Payment> pagosPrestamo = paymentRepo.findByLoanIdAndArchivadoFalse(loan.getId());
            saldoTotalConInteres += calcularSaldoConInteres(loan, pagosPrestamo);
            interesMesActual     += calcularInteresMes(loan, pagosPrestamo);
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("totalLoaned",          totalLoaned);
        resp.put("totalCollected",       totalCollected);
        resp.put("pending",              pending);
        resp.put("activeLoans",          (long) activeLoans.size());
        resp.put("completed",            completed);
        resp.put("overdue",              overdue);
        resp.put("todayCollected",       todayCollected);
        resp.put("todayPayments",        (long) todayPay.size());
        resp.put("chart",                chart);
        resp.put("saldoTotalConInteres", saldoTotalConInteres);
        resp.put("interesMesActual",     interesMesActual);

        // ─── Total cobrado del MES en curso (se "renueva" solo al cambiar de mes).
        // Incluye todos los pagos del usuario (también los archivados por renovación
        // de crédito, porque esa plata sí se cobró) y descuenta las devoluciones.
        java.time.YearMonth mesActual = java.time.YearMonth.now(ZONA);
        double cobradoMes = 0;
        long   pagosMes   = 0;
        for (Payment p : paymentRepo.findByUserId(uid)) {
            if (p.getDate() == null) continue;
            if (java.time.YearMonth.from(p.getDate()).equals(mesActual)) {
                cobradoMes += p.getAmount();
                if (p.getAmount() > 0) pagosMes++;
            }
        }
        resp.put("collectedMonth",       cobradoMes);
        resp.put("collectedMonthCount",  pagosMes);
        resp.put("collectedMonthYear",   mesActual.getYear());
        resp.put("collectedMonthNumber", mesActual.getMonthValue());
        resp.put("collectedMonthLabel",  MESES[mesActual.getMonthValue() - 1] + " " + mesActual.getYear());
        return ResponseEntity.ok(resp);
    }

    private static final java.time.ZoneId ZONA = java.time.ZoneId.of("America/Bogota");
    private static final String[] MESES = {"enero", "febrero", "marzo", "abril", "mayo", "junio",
            "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"};

    /**
     * Historial de lo cobrado mes a mes (más reciente primero), con el año de cada
     * mes. Incluye los meses sin cobros (en 0) desde el primer pago hasta hoy.
     */
    @GetMapping("/historial-cobrado")
    public ResponseEntity<?> historialCobrado(HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");

        TreeMap<java.time.YearMonth, double[]> porMes = new TreeMap<>();
        for (Payment p : paymentRepo.findByUserId(uid)) {
            if (p.getDate() == null) continue;
            double[] acc = porMes.computeIfAbsent(java.time.YearMonth.from(p.getDate()), k -> new double[2]);
            acc[0] += p.getAmount();
            if (p.getAmount() > 0) acc[1]++;
        }

        java.time.YearMonth actual = java.time.YearMonth.now(ZONA);
        if (porMes.isEmpty()) porMes.put(actual, new double[2]);
        java.time.YearMonth desde = porMes.firstKey();
        java.time.YearMonth hasta = porMes.lastKey().isAfter(actual) ? porMes.lastKey() : actual;

        List<Map<String, Object>> meses = new ArrayList<>();
        double granTotal = 0;
        for (java.time.YearMonth ym = hasta; !ym.isBefore(desde); ym = ym.minusMonths(1)) {
            double[] acc = porMes.getOrDefault(ym, new double[2]);
            granTotal += acc[0];
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("year",    ym.getYear());
            m.put("month",   ym.getMonthValue());
            m.put("label",   MESES[ym.getMonthValue() - 1] + " " + ym.getYear());
            m.put("total",   acc[0]);
            m.put("count",   (long) acc[1]);
            m.put("current", ym.equals(actual));
            meses.add(m);
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("months",     meses);
        resp.put("grandTotal", granTotal);
        return ResponseEntity.ok(resp);
    }

    /**
     * Cuánta plata falta por cobrar de un préstamo, incluyendo el interés
     * (no solo el capital). Usa la misma fórmula que la pantalla de detalle
     * para cada tipo de préstamo, así que coincide con lo que ve el usuario
     * ahí. Baja automáticamente a medida que se registran pagos.
     */
    private double calcularSaldoConInteres(Loan loan, List<Payment> pagos) {
        double paidTotal = pagos.stream().mapToDouble(Payment::getAmount).sum();
        String tipo = loan.getLoanType() != null ? loan.getLoanType() : "normal";

        switch (tipo) {
            case "grande": {
                // Revolvente: no tiene un "total" fijo (el interés se cobra
                // mes a mes sobre el saldo). Lo que realmente se adeuda ahora
                // es el capital pendiente más el interés del ciclo actual.
                double paidCapital = pagos.stream()
                        .filter(p -> "capital".equals(p.getPaymentType()) || "normal".equals(p.getPaymentType()))
                        .filter(p -> p.getAmount() > 0)
                        .mapToDouble(Payment::getAmount).sum();
                double saldoCapital = Math.max(loan.getAmount() - paidCapital, 0);
                double intMes = saldoCapital * loan.getInterest() / 100.0;
                return saldoCapital + intMes;
            }
            case "metodo": {
                double P = loan.getAmount();
                double r = loan.getInterest() / 100.0;
                int n = loan.getTotalInstallments() > 0 ? loan.getTotalInstallments() : 1;
                double cuota = calcCuotaFija(P, r, n);
                double total = cuota * n;
                return Math.max(total - paidTotal, 0);
            }
            case "extra": {
                int n = loan.getTotalInstallments() > 0 ? loan.getTotalInstallments() : 1;
                double total = loan.getInstallmentAmount() * n;
                return Math.max(total - paidTotal, 0);
            }
            default: {
                double total = loan.getAmount() + (loan.getAmount() * loan.getInterest() / 100.0);
                return Math.max(total - paidTotal, 0);
            }
        }
    }

    /**
     * Interés que corresponde al mes/ciclo actual de un préstamo (no
     * acumulado histórico). Como se recalcula en cada carga a partir del
     * estado actual del préstamo (saldo pendiente, cuotas pagadas, etc.),
     * automáticamente queda al día cuando entra un nuevo mes.
     */
    private double calcularInteresMes(Loan loan, List<Payment> pagos) {
        String tipo = loan.getLoanType() != null ? loan.getLoanType() : "normal";

        switch (tipo) {
            case "grande": {
                double paidCapital = pagos.stream()
                        .filter(p -> "capital".equals(p.getPaymentType()) || "normal".equals(p.getPaymentType()))
                        .filter(p -> p.getAmount() > 0)
                        .mapToDouble(Payment::getAmount).sum();
                double saldoCapital = Math.max(loan.getAmount() - paidCapital, 0);
                return saldoCapital * loan.getInterest() / 100.0;
            }
            case "metodo": {
                double P = loan.getAmount();
                double r = loan.getInterest() / 100.0;
                int n = loan.getTotalInstallments() > 0 ? loan.getTotalInstallments() : 1;
                long cuotasCapPositivas = pagos.stream()
                        .filter(p -> "capital".equals(p.getPaymentType()) && p.getAmount() > 0)
                        .count();
                long cuotasCapRevertidas = pagos.stream()
                        .filter(p -> p.getAmount() < 0)
                        .count();
                int cuotasPagadas = (int) Math.max(cuotasCapPositivas - cuotasCapRevertidas, 0);
                double cuota = calcCuotaFija(P, r, n);
                double saldo = P;
                for (int i = 0; i < cuotasPagadas; i++) {
                    double intMes = saldo * r;
                    double capMes = cuota - intMes;
                    saldo = Math.max(saldo - capMes, 0);
                }
                return saldo * r;
            }
            case "extra": {
                int meses = Math.max(loan.getMonths(), 1);
                double totalInteres = loan.getAmount() * (loan.getInterest() / 100.0) * meses;
                return totalInteres / meses;
            }
            default: {
                // Interés mensual "plano" sobre el capital del préstamo.
                return loan.getAmount() * loan.getInterest() / 100.0;
            }
        }
    }

    private double calcCuotaFija(double P, double r, int n) {
        if (r == 0) return P / n;
        return P * r / (1 - Math.pow(1 + r, -n));
    }

    private String dayLabel(LocalDateTime day, int daysAgo) {
        if (daysAgo == 0) return "Hoy";
        if (daysAgo == 1) return "Ayer";
        String[] days = {"Lun","Mar","Mié","Jue","Vie","Sáb","Dom"};
        int dow = day.getDayOfWeek().getValue() - 1;
        return days[dow] + " " + day.getDayOfMonth();
    }
}

// ─── Notificaciones (comprobantes de pago + avisos del admin) ─────────────────
@RestController
@RequestMapping("/api/notifications")
class NotificationController {

    @Autowired private com.diariopay.repository.PaymentProofRepository proofRepo;
    @Autowired private com.diariopay.repository.SystemNotificationRepository systemNotifRepo;

    // Los ids que salen hacia el front van prefijados para saber, al marcar
    // como leído, si hay que tocar la colección de comprobantes o la de
    // notificaciones de difusión del admin.
    private static final String PREFIJO_SISTEMA = "sys_";

    /** GET /api/notifications -> comprobantes subidos por los prestatarios + avisos del admin, mezclados por fecha */
    @GetMapping
    public ResponseEntity<?> listar(HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");

        List<com.diariopay.model.PaymentProof> proofs = proofRepo.findByUserIdOrderByFechaDesc(uid);
        List<com.diariopay.model.SystemNotification> avisos = systemNotifRepo.findAllByOrderByFechaDesc();

        List<Map<String, Object>> items = new ArrayList<>();

        for (com.diariopay.model.PaymentProof p : proofs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId());
            m.put("tipo", "proof");
            m.put("loanId", p.getLoanId());
            m.put("borrower", p.getBorrower());
            m.put("phone", p.getPhone());
            m.put("amount", p.getAmount());
            m.put("note", p.getNote());
            m.put("imageBase64", p.getImageBase64());
            m.put("estado", p.getEstado());
            m.put("leido", p.isLeido());
            m.put("fecha", p.getFecha());
            items.add(m);
        }

        for (com.diariopay.model.SystemNotification n : avisos) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", PREFIJO_SISTEMA + n.getId());
            m.put("tipo", "sistema");
            m.put("titulo", n.getTitulo());
            m.put("mensaje", n.getMensaje());
            m.put("leido", n.isLeidoPor(uid));
            m.put("fecha", n.getFecha());
            items.add(m);
        }

        // Mezclamos por fecha, lo más reciente primero
        items.sort((a, b) -> {
            LocalDateTime fa = (LocalDateTime) a.get("fecha");
            LocalDateTime fb = (LocalDateTime) b.get("fecha");
            if (fa == null || fb == null) return 0;
            return fb.compareTo(fa);
        });

        long noLeidas = items.stream().filter(m -> !(boolean) m.get("leido")).count();
        return ResponseEntity.ok(Map.of("noLeidas", noLeidas, "items", items));
    }

    /** GET /api/notifications/count -> solo el conteo de no leídas (para el badge, liviano) */
    @GetMapping("/count")
    public ResponseEntity<?> contar(HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");

        long noLeidasProofs = proofRepo.countByUserIdAndLeidoFalse(uid);
        long noLeidasAvisos = systemNotifRepo.findAllByOrderByFechaDesc().stream()
                .filter(n -> !n.isLeidoPor(uid))
                .count();

        return ResponseEntity.ok(Map.of("noLeidas", noLeidasProofs + noLeidasAvisos));
    }

    /** PUT /api/notifications/{id}/leido -> marca una notificación (comprobante o aviso) como vista */
    @PutMapping("/{id}/leido")
    public ResponseEntity<?> marcarLeido(@PathVariable String id, HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");

        if (id.startsWith(PREFIJO_SISTEMA)) {
            String realId = id.substring(PREFIJO_SISTEMA.length());
            Optional<com.diariopay.model.SystemNotification> opt = systemNotifRepo.findById(realId);
            if (opt.isEmpty()) return ResponseEntity.status(404).body("No encontrado");
            com.diariopay.model.SystemNotification n = opt.get();
            n.getLeidoPor().add(uid);
            systemNotifRepo.save(n);
            return ResponseEntity.ok(Map.of("ok", true));
        }

        Optional<com.diariopay.model.PaymentProof> opt = proofRepo.findById(id);
        if (opt.isEmpty() || !opt.get().getUserId().equals(uid))
            return ResponseEntity.status(404).body("No encontrado");

        com.diariopay.model.PaymentProof p = opt.get();
        p.setLeido(true);
        proofRepo.save(p);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** PUT /api/notifications/leer-todas -> marca todas como vistas (comprobantes + avisos) */
    @PutMapping("/leer-todas")
    public ResponseEntity<?> marcarTodasLeidas(HttpSession session) {
        String uid = (String) session.getAttribute("userId");
        if (uid == null) return ResponseEntity.status(401).body("Unauthorized");

        List<com.diariopay.model.PaymentProof> pendientes = proofRepo.findByUserIdAndLeidoFalseOrderByFechaDesc(uid);
        pendientes.forEach(p -> p.setLeido(true));
        proofRepo.saveAll(pendientes);

        List<com.diariopay.model.SystemNotification> avisos = systemNotifRepo.findAllByOrderByFechaDesc().stream()
                .filter(n -> !n.isLeidoPor(uid))
                .toList();
        avisos.forEach(n -> n.getLeidoPor().add(uid));
        systemNotifRepo.saveAll(avisos);

        return ResponseEntity.ok(Map.of("ok", true));
    }
}
