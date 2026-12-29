package com.atleta.demo.exception;
public class MessageTest {
    static void equal(Object expected,Object actual) {
        if (!java.util.Objects.equals(expected,actual)) throw new AssertionError("CR_ASSERTION: "+expected+" != "+actual);
    }
    public static void main(String[] args) {
        equal("missing", new MatchNotFoundException("missing").getMessage());
        equal("missing [ID del partido: 28]", new MatchNotFoundException("missing",28L).getMessage());
        equal("missing [Criterios de búsqueda: invitación]", new MatchNotFoundException("missing",null,"invitación").getMessage());
        equal("missing [ID del partido: 28] [Criterios de búsqueda: invitación]",new MatchNotFoundException("missing",28L,"invitación").getMessage());
    }
}
