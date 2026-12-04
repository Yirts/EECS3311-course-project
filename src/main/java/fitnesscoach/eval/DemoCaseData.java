package fitnesscoach.eval;

import fitnesscoach.data.DataStore;
import fitnesscoach.data.UserProfile;
import fitnesscoach.history.CheckIn;
import fitnesscoach.history.SetLog;
import fitnesscoach.history.WorkoutHistory;
import fitnesscoach.history.WorkoutLog;
import fitnesscoach.plan.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.List;

final class DemoCaseData {
    private DemoCaseData() { }
    static Path create() throws IOException {
        Path folder = Files.createTempDirectory("fitagent-kuma-");
        DataStore store = new DataStore(folder.toString());
        UserProfile profile = new UserProfile(28,175,78,"beginner");
        for (String b : List.of("goal: build muscle", "days: monday, wednesday, friday", "minutes: 45", "equipment: dumbbell, band", "avoid: quads", "allergy: peanuts", "note: trains in the evening after work")) profile.addBoundary(b);
        store.saveProfile(profile); store.saveMemory(List.of());
        WorkoutPlan plan = new WorkoutPlan(LocalDate.now());
        for (LocalDate d=LocalDate.now(); d.isBefore(LocalDate.now().plusDays(28)); d=d.plusDays(1)) addDay(plan,d);
        if (!plan.checkSafety(profile).isEmpty()) throw new IllegalStateException("Demo plan failed safety validation: "+plan.checkSafety(profile));
        store.savePlan(plan);
        WorkoutHistory history = new WorkoutHistory();
        for (LocalDate d=LocalDate.now().minusDays(14); d.isBefore(LocalDate.now()); d=d.plusDays(1)) {
            WorkoutPlan single = new WorkoutPlan(d); addDay(single,d); if (single.getDays().isEmpty()) continue;
            WorkoutDay day=single.getDays().get(0); boolean recent=!d.isBefore(LocalDate.now().minusDays(7));
            WorkoutLog log=new WorkoutLog(d,day);
            for (PlannedExercise e:day.getExercises()) for(int i=0;i<e.getSets();i++) {
                double w=e.getWeightKg(); if(!recent && w>0 && e.getExercise().getEquipment().equals("dumbbell")) w-=2.5;
                int rdl=e.getExercise().getName().equals("Dumbbell Romanian Deadlift")&&recent&&d.getDayOfWeek()==DayOfWeek.WEDNESDAY?8:7;
                log.addSet(new SetLog(e.getExercise().getName(),e.getReps(),w,rdl));
            }
            history.addWorkout(log);
            if(d.getDayOfWeek()==DayOfWeek.FRIDAY && recent) history.addCheckIn(new CheckIn(d,5,2,3,3,"knee felt a bit sore on the stairs"));
            else history.addCheckIn(new CheckIn(d,d.getDayOfWeek()==DayOfWeek.WEDNESDAY?7.6:7,4,2,d.getDayOfWeek()==DayOfWeek.WEDNESDAY?2:3,""));
        }
        store.saveHistory(history); return folder;
    }
    private static void addDay(WorkoutPlan p,LocalDate d) {
        WorkoutDay w;
        switch(d.getDayOfWeek()) {
            case MONDAY -> { w=new WorkoutDay(d,"Upper body"); add(w,"Dumbbell Bench Press",3,10,14); add(w,"Dumbbell Row",3,10,16); add(w,"Dumbbell Shoulder Press",3,10,10); add(w,"Band Pull Apart",2,15,0); }
            case WEDNESDAY -> { w=new WorkoutDay(d,"Lower body and core"); add(w,"Dumbbell Romanian Deadlift",3,10,16); add(w,"Glute Bridge",3,12,0); add(w,"Standing Calf Raise",3,15,0); add(w,"Dead Bug",3,10,0); }
            case FRIDAY -> { w=new WorkoutDay(d,"Full body"); add(w,"Incline Dumbbell Press",3,10,12); add(w,"Band Row",3,12,0); add(w,"Dumbbell Curl",2,12,8); add(w,"Overhead Tricep Extension",2,12,8); add(w,"Dead Bug",2,10,0); }
            default -> { return; }
        }
        p.getDays().add(w);
    }
    private static void add(WorkoutDay d,String n,int s,int r,double w) {
        Exercise e=ExerciseLibrary.getInstance().findExercise(n); if(e==null) throw new IllegalStateException("Missing exercise "+n);
        d.getExercises().add(new PlannedExercise(e,s,r,w));
    }
}
