package com.trade101.domain.stock.service;

import org.springframework.stereotype.Component;

@Component
class StockChartRequestPriority {
    private int users;
    private boolean automatic;

    synchronized Reservation userRequest() {
        users++;
        return new Reservation(false);
    }

    synchronized Reservation backgroundPage(boolean duringSession) {
        if (automatic || duringSession && users > 0) {
            return null;
        }
        automatic = true;
        return new Reservation(true);
    }

    final class Reservation implements AutoCloseable {
        private final boolean background;
        private boolean closed;

        private Reservation(boolean background) {
            this.background = background;
        }

        @Override
        public void close() {
            synchronized (StockChartRequestPriority.this) {
                if (closed) {
                    return;
                }
                closed = true;
                if (background) {
                    automatic = false;
                } else {
                    users--;
                }
            }
        }
    }
}
