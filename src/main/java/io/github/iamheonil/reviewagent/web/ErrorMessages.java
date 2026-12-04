package io.github.iamheonil.reviewagent.web;

import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;

/** 연결 테스트 실패를 화면에 보여 줄 문장으로. SDK 예외 메시지("Canceled" 등)만으로는 원인을 알기 어렵다. */
final class ErrorMessages {

    private ErrorMessages() {
    }

    static String explain(Throwable e) {
        Throwable root = e;
        String hint = null;
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            root = t;
            String m = t.getMessage() == null ? "" : t.getMessage();
            if (t instanceof UnknownHostException) {
                hint = "서버 주소를 찾지 못함 (DNS). 인터넷·Docker 네트워크·VPN 을 확인하세요";
            } else if (t instanceof ConnectException) {
                hint = "서버에 연결하지 못함. 주소·방화벽·프록시를 확인하세요";
            } else if (hint == null && (t instanceof SocketTimeoutException || t instanceof HttpTimeoutException
                    || t instanceof InterruptedIOException || m.equalsIgnoreCase("canceled") || m.equalsIgnoreCase("timeout")
                    || m.toLowerCase().contains("timed out"))) {
                hint = "응답 없음 (시간 초과). 키 문제가 아니라 서버까지 연결이 안 되거나 느린 경우가 많습니다. 인터넷·Docker 네트워크·VPN 을 확인하세요";
            }
        }
        String m = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
        String base = root == e ? m : e.getMessage() + " (" + m + ")";
        return hint == null ? base : hint + " · " + base;
    }
}
