package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

// 문장 하나에 싣는 바인드 값의 상한이다. PostgreSQL JDBC는 문장 하나에 바인드 값을 65,535개까지 받는다. IN 목록이
// 이보다 길면 이 크기로 나눠 여러 번 읽고, 보통은 목록이 훨씬 짧아 쿼리 하나로 끝난다.
internal object BindLimits {
    // 같은 문장의 다른 조건이 쓰는 바인드 값 몇 개를 더해도 한도를 넘지 않도록 넉넉히 낮게 잡는다.
    const val MAX_IN_LIST = 30_000
}
