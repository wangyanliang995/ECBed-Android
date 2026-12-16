import com.ecbed.remote.Protocol;
public class ProtocolTest {
static void check(boolean b){if(!b)throw new AssertionError();}
public static void main(String[] args){
check(Protocol.hex(Protocol.frame(1,Protocol.HEAD_UP)).equals("01 01 01 01 00 00 00 00"));
check(Protocol.hex(Protocol.frame(3,Protocol.STOP)).equals("03 01 01 00 00 00 00 00"));
check(Protocol.hex(Protocol.frame(4,Protocol.M2)).equals("04 01 13 03 00 00 00 00"));
check(Protocol.next(255)==0);check(Protocol.next(0)==1);
int s=231;for(int i=0;i<512;i++){int n=Protocol.next(s);check(n!=s);s=n;}System.out.println("Protocol tests passed");}}